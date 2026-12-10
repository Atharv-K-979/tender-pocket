package com.tenderpocket.cache;

import com.tenderpocket.models.Tender;
import com.tenderpocket.repositories.TenderRepository;
import com.tenderpocket.services.TenderStatusResolver;
import com.tenderpocket.utils.TenderDateSort;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.beans.PropertyDescriptor;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * An in-memory copy of every tender in the shape the tender list returns, so that listing,
 * filtering and paging tenders does not read the whole table from the database on every request.
 *
 * The copy keeps itself up to date instead of being rebuilt. {@link DataVersion} records the ID of
 * every tender changed through the application; the next request reads only those tenders and puts
 * them into the list. Approval requests and comments are not in the list, so they do not touch it.
 * When the day changes, each tender's displayed status (which depends on the date) is worked out
 * again from the copy, without reading the database. Every {@code tender.list.full-refresh-minutes}
 * a background thread reads every tender again and swaps the result in, so that rows edited
 * directly in the database are picked up too; no request waits for that.
 *
 * Setting {@code tender.list.incremental=false} goes back to the earlier behaviour: the whole copy
 * is rebuilt on the next request after any tender, approval request or comment change, when the day
 * changes, and at the latest every {@link #MAX_AGE_MILLIS}.
 *
 * Items are shared between requests and must never be modified; callers copy an item before
 * changing it.
 */
@Service
public class TenderListSnapshot {

    /** Rebuild-on-change mode only: longest time a snapshot is reused when nothing was changed through the application. */
    static final long MAX_AGE_MILLIS = 60_000;

    /** Tenders read from the database per query when the whole list is read. */
    static final int LOAD_BATCH_SIZE = 2_000;

    /** Changed tenders read per query. */
    static final int CHANGED_BATCH_SIZE = 500;

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    /**
     * A tender in list shape, with its status resolved for the snapshot's day, plus its date sort keys.
     * {@code storedStatus} is the status as stored in the database, kept so that the displayed status
     * can be resolved again when the day changes.
     */
    public record Item(Tender tender, long scrapedAtKey, long dueDateKey, String storedStatus) {}

    /**
     * @param version        {@link DataVersion#tenders()} (rebuild-on-change mode: {@link DataVersion#tenderData()}) the items include
     * @param unknownChanges {@link DataVersion#unknownTenderChanges()} the items include
     * @param loadedAtMillis when every tender was last read from the database
     */
    private record Snapshot(List<Item> items, long version, long unknownChanges, String todayIST, LocalDate serverToday, long loadedAtMillis) {}

    /** Every tender read from the database, in list shape, with the position of each ID in the list. */
    private record Loaded(List<Item> items, Map<String, Integer> indexById) {}

    @Autowired
    private TenderRepository tenderRepository;

    @Value("${tender.list.incremental:true}")
    private boolean incremental = true;

    @Value("${tender.list.full-refresh-minutes:15}")
    private long fullRefreshMinutes = 15;

    /** Compares each background refresh with the list in memory and logs the tenders that differ. */
    @Value("${tender.list.verify-refresh:false}")
    private boolean verifyRefresh = false;

    private volatile Snapshot current;
    private final Object buildLock = new Object();

    // The fields below are only read and written while holding buildLock.

    /** Position of each tender ID in the current snapshot's list. */
    private Map<String, Integer> indexById = new HashMap<>();
    /** Goes up each time the whole list is replaced or dropped; a background refresh that started before is discarded. */
    private long epoch;
    /** Not null while a background refresh is reading: the IDs applied to the list meanwhile, to be applied to its result too. */
    private Set<String> appliedDuringRefresh;

    private ScheduledExecutorService refresher;

    @PostConstruct
    void start() {
        if (!incremental) {
            System.out.println("[TenderList] tender.list.incremental=false: the list is rebuilt after every change.");
            return;
        }
        if (fullRefreshMinutes <= 0) {
            System.out.println("[TenderList] The list applies each tender change as it happens; background refresh is off.");
            return;
        }
        System.out.println("[TenderList] The list applies each tender change as it happens; background refresh every " + fullRefreshMinutes + " min.");
        refresher = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "tender-list-refresh");
            thread.setDaemon(true);
            return thread;
        });
        refresher.scheduleWithFixedDelay(this::refreshSafely, fullRefreshMinutes, fullRefreshMinutes, TimeUnit.MINUTES);
    }

    @PreDestroy
    void stop() {
        if (refresher != null) {
            refresher.shutdownNow();
        }
    }

    /**
     * Returns every tender in list shape, with the status resolved for {@code todayIST}, in no particular order.
     */
    public List<Item> items(String todayIST) {
        if (!incremental) {
            return itemsRebuiltOnChange(todayIST);
        }
        Snapshot snapshot = current;
        if (isUpToDate(snapshot, todayIST)) {
            return snapshot.items();
        }
        synchronized (buildLock) {
            snapshot = current;
            if (isUpToDate(snapshot, todayIST)) {
                return snapshot.items();
            }
            snapshot = broughtUpToDate(snapshot, todayIST);
            current = snapshot;
            return snapshot.items();
        }
    }

    private static boolean isUpToDate(Snapshot snapshot, String todayIST) {
        return snapshot != null
                && snapshot.version() == DataVersion.tenders()
                && snapshot.todayIST().equals(todayIST)
                && snapshot.serverToday().equals(LocalDate.now());
    }

    /** Called with buildLock held. */
    private Snapshot broughtUpToDate(Snapshot snapshot, String todayIST) {
        // Read the counters before the changed IDs and the rows. A change committed after this point
        // moves the counter on, so the next request looks again instead of trusting this snapshot.
        long version = DataVersion.tenders();
        long unknownChanges = DataVersion.unknownTenderChanges();
        LocalDate serverToday = LocalDate.now();

        if (snapshot == null || snapshot.unknownChanges() != unknownChanges) {
            // First request after a start, or a change that did not say which tenders it touched.
            // Every row is read after the IDs are taken, so the result includes those changes.
            Set<String> included = DataVersion.drainChangedTenderIds();
            long startedAt = System.currentTimeMillis();
            Loaded loaded;
            try {
                loaded = loadEveryTender(todayIST);
            } catch (RuntimeException e) {
                DataVersion.requeueChangedTenderIds(included);
                throw e;
            }
            indexById = loaded.indexById();
            epoch++;
            System.out.println("[TenderList] Read " + loaded.items().size() + " tenders in " + (System.currentTimeMillis() - startedAt) + " ms.");
            return new Snapshot(Collections.unmodifiableList(loaded.items()), version, unknownChanges, todayIST, serverToday, System.currentTimeMillis());
        }

        List<Item> items = snapshot.items();
        if (!snapshot.todayIST().equals(todayIST) || !snapshot.serverToday().equals(serverToday)) {
            items = resolvedForDay(items, todayIST);
        }
        Set<String> changedIds = DataVersion.drainChangedTenderIds();
        if (!changedIds.isEmpty()) {
            List<Tender> rows;
            try {
                rows = readTenders(changedIds);
            } catch (RuntimeException e) {
                DataVersion.requeueChangedTenderIds(changedIds);
                throw e;
            }
            if (appliedDuringRefresh != null) {
                appliedDuringRefresh.addAll(changedIds);
            }
            try {
                items = withChangesApplied(items, indexById, changedIds, rows, todayIST);
            } catch (RuntimeException | Error e) {
                // The list and its index may no longer match: drop both, so the next request reads everything again.
                current = null;
                indexById = new HashMap<>();
                epoch++;
                throw e;
            }
        }
        return new Snapshot(items, version, unknownChanges, todayIST, serverToday, snapshot.loadedAtMillis());
    }

    /**
     * Reads every tender again in the background and swaps the result in. Requests keep using the list
     * in memory while this runs. Tenders changed through the application meanwhile are read once more
     * before the swap, so the new list never loses a change the old one already had.
     */
    void refreshInBackground() {
        long epochAtStart;
        synchronized (buildLock) {
            if (current == null || appliedDuringRefresh != null) {
                return; // nothing loaded yet (the first request loads it), or a refresh is already running
            }
            appliedDuringRefresh = new HashSet<>();
            epochAtStart = epoch;
        }
        long startedAt = System.currentTimeMillis();
        String todayIST = ZonedDateTime.now(IST).toLocalDate().toString();
        // The day the statuses below are resolved for. If it changes while reading, the next request resolves them again.
        LocalDate serverToday = LocalDate.now();
        Loaded loaded;
        try {
            loaded = loadEveryTender(todayIST);
        } catch (RuntimeException | Error e) {
            synchronized (buildLock) {
                appliedDuringRefresh = null;
            }
            throw e;
        }
        synchronized (buildLock) {
            Set<String> appliedMeanwhile = appliedDuringRefresh;
            appliedDuringRefresh = null;
            Snapshot before = current;
            if (before == null || epoch != epochAtStart) {
                return; // the whole list was read again by a request meanwhile: that result is newer
            }
            long version = DataVersion.tenders();
            long unknownChanges = DataVersion.unknownTenderChanges();
            if (unknownChanges != before.unknownChanges()) {
                return; // a change that did not name its tenders arrived: the next request reads everything
            }
            Set<String> changedIds = new HashSet<>(appliedMeanwhile);
            changedIds.addAll(DataVersion.drainChangedTenderIds());
            List<Item> items;
            try {
                items = changedIds.isEmpty()
                        ? Collections.unmodifiableList(loaded.items())
                        : withChangesApplied(loaded.items(), loaded.indexById(), changedIds, readTenders(changedIds), todayIST);
            } catch (RuntimeException | Error e) {
                // Nothing was swapped in: the list in memory still needs these changes.
                DataVersion.requeueChangedTenderIds(changedIds);
                throw e;
            }
            int differing = verifyRefresh ? logDifferences(before.items(), items, changedIds) : -1;
            indexById = loaded.indexById();
            epoch++;
            current = new Snapshot(items, version, unknownChanges, todayIST, serverToday, System.currentTimeMillis());
            System.out.println("[TenderList] Background refresh: " + items.size() + " tenders in " + (System.currentTimeMillis() - startedAt) + " ms"
                    + (differing >= 0 ? ", " + differing + " differed from the list in memory." : "."));
        }
    }

    private void refreshSafely() {
        try {
            refreshInBackground();
        } catch (Throwable t) {
            System.err.println("[TenderList] Background refresh failed, the list in memory stays in use: " + t.getMessage());
        }
    }

    /** Reads every tender in ID order, a batch at a time, keeping only the list copy of each. */
    private Loaded loadEveryTender(String todayIST) {
        List<Item> items = new ArrayList<>();
        Map<String, Integer> index = new HashMap<>();
        Pageable batch = PageRequest.of(0, LOAD_BATCH_SIZE);
        String lastId = null;
        while (true) {
            List<Tender> rows = lastId == null
                    ? tenderRepository.findListBatch(batch)
                    : tenderRepository.findListBatchAfter(lastId, batch);
            if (rows == null || rows.isEmpty()) {
                break;
            }
            for (Tender row : rows) {
                Item item = toItem(row, todayIST);
                Integer position = index.get(row.getId());
                if (position == null) {
                    index.put(row.getId(), items.size());
                    items.add(item);
                } else {
                    items.set(position, item);
                }
            }
            if (rows.size() < LOAD_BATCH_SIZE) {
                break;
            }
            lastId = rows.get(rows.size() - 1).getId();
        }
        return new Loaded(items, index);
    }

    private List<Tender> readTenders(Set<String> ids) {
        List<Tender> rows = new ArrayList<>(ids.size());
        List<String> batch = new ArrayList<>(Math.min(ids.size(), CHANGED_BATCH_SIZE));
        for (String id : ids) {
            batch.add(id);
            if (batch.size() == CHANGED_BATCH_SIZE) {
                rows.addAll(tenderRepository.findAllById(batch));
                batch = new ArrayList<>(CHANGED_BATCH_SIZE);
            }
        }
        if (!batch.isEmpty()) {
            rows.addAll(tenderRepository.findAllById(batch));
        }
        return rows;
    }

    /**
     * Returns a new list with the changed tenders replaced, new ones added and deleted ones removed
     * (a changed ID with no row was deleted). The given list is not modified; {@code index} is updated
     * to match the returned list.
     */
    private static List<Item> withChangesApplied(List<Item> current, Map<String, Integer> index, Set<String> changedIds,
                                                 List<Tender> rows, String todayIST) {
        Map<String, Tender> rowById = new HashMap<>();
        for (Tender row : rows) {
            rowById.put(row.getId(), row);
        }
        List<Item> items = new ArrayList<>(current);
        for (String id : changedIds) {
            Tender row = rowById.get(id);
            Integer position = index.get(id);
            if (row != null) {
                Item item = toItem(row, todayIST);
                if (position != null) {
                    items.set(position, item);
                } else {
                    index.put(id, items.size());
                    items.add(item);
                }
            } else if (position != null) {
                // Deleted: move the last item into its place, so no other position changes.
                int last = items.size() - 1;
                Item moved = items.remove(last);
                index.remove(id);
                if (position != last) {
                    items.set(position, moved);
                    index.put(moved.tender().getId(), position);
                }
            }
        }
        return Collections.unmodifiableList(items);
    }

    /** The same list with every status resolved for the new day. Items whose status stays the same are reused. */
    private static List<Item> resolvedForDay(List<Item> current, String todayIST) {
        List<Item> items = new ArrayList<>(current.size());
        for (Item item : current) {
            Tender tender = item.tender();
            String status = TenderStatusResolver.resolve(item.storedStatus(), tender.getDueDate(), tender.getAssignedAt(),
                    tender.getScrapedAt(), tender.getPublishDate(), tender.getMisExecutive(), todayIST);
            if (Objects.equals(status, tender.getStatus())) {
                items.add(item);
            } else {
                Tender copy = summaryCopy(tender);
                copy.setStatus(status);
                items.add(new Item(copy, item.scrapedAtKey(), item.dueDateKey(), item.storedStatus()));
            }
        }
        return Collections.unmodifiableList(items);
    }

    private static Item toItem(Tender row, String todayIST) {
        Tender copy = summaryCopy(row);
        copy.setStatus(TenderStatusResolver.resolve(row, todayIST));
        return new Item(copy, TenderDateSort.key(copy.getScrapedAt()), TenderDateSort.key(copy.getDueDate()), row.getStatus());
    }

    /**
     * The tender as the list returns it: every field except the large text fields that only the
     * tender page needs (the same fields the list has always left out).
     */
    public static Tender summaryCopy(Tender source) {
        Tender copy = new Tender();
        BeanUtils.copyProperties(source, copy);
        copy.setAiDetailsSummary(null);
        copy.setAiHistorySummary(null);
        copy.setDownloadedDocs(null);
        copy.setLossReason(null);
        return copy;
    }

    // ── tender.list.verify-refresh ─────────────────────────────────────────────────────────

    private static final List<Method> TENDER_GETTERS = tenderGetters();

    private static List<Method> tenderGetters() {
        List<Method> getters = new ArrayList<>();
        for (PropertyDescriptor property : BeanUtils.getPropertyDescriptors(Tender.class)) {
            Method getter = property.getReadMethod();
            if (getter != null && getter.getDeclaringClass() == Tender.class) {
                getters.add(getter);
            }
        }
        return getters;
    }

    /** True when both tenders have the same value in every field. */
    static boolean sameFields(Tender a, Tender b) {
        try {
            for (Method getter : TENDER_GETTERS) {
                if (!Objects.equals(getter.invoke(a), getter.invoke(b))) {
                    return false;
                }
            }
            return true;
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    /**
     * Counts the tenders that differ between the list in memory and a fresh read, leaving out the ones
     * just changed through the application, and logs the first few. A difference means a row was
     * edited directly in the database, or a change was missed.
     */
    private static int logDifferences(List<Item> inMemory, List<Item> fresh, Set<String> justChanged) {
        Map<String, Item> before = new HashMap<>();
        for (Item item : inMemory) {
            before.put(item.tender().getId(), item);
        }
        int differing = 0;
        List<String> examples = new ArrayList<>();
        for (Item item : fresh) {
            String id = item.tender().getId();
            Item old = before.remove(id);
            if (justChanged.contains(id)) {
                continue;
            }
            if (old == null || !Objects.equals(old.storedStatus(), item.storedStatus()) || !sameFields(old.tender(), item.tender())) {
                differing++;
                if (examples.size() < 10) examples.add(id);
            }
        }
        for (String id : before.keySet()) {
            if (!justChanged.contains(id)) {
                differing++;
                if (examples.size() < 10) examples.add(id);
            }
        }
        if (differing > 0) {
            System.out.println("[TenderList] Refresh check: " + differing + " tenders differed from the list in memory, for example " + examples);
        }
        return differing;
    }

    // ── tender.list.incremental=false: rebuild the whole list after every change ─────────────

    private List<Item> itemsRebuiltOnChange(String todayIST) {
        Snapshot snapshot = current;
        if (isFresh(snapshot, todayIST)) {
            return snapshot.items();
        }
        synchronized (buildLock) {
            snapshot = current;
            if (isFresh(snapshot, todayIST)) {
                return snapshot.items();
            }
            // Read the counter before the rows: a change committed while building moves the counter
            // on, so this snapshot is treated as stale on the next request instead of being trusted.
            long version = DataVersion.tenderData();
            LocalDate serverToday = LocalDate.now();
            DataVersion.drainChangedTenderIds(); // not used in this mode; emptied so they do not pile up
            List<Tender> rows = tenderRepository.findAll();
            List<Item> items = new ArrayList<>(rows.size());
            for (Tender row : rows) {
                items.add(toItem(row, todayIST));
            }
            Snapshot built = new Snapshot(Collections.unmodifiableList(items), version, 0L, todayIST, serverToday, System.currentTimeMillis());
            current = built;
            return built.items();
        }
    }

    private static boolean isFresh(Snapshot snapshot, String todayIST) {
        return snapshot != null
                && snapshot.version() == DataVersion.tenderData()
                && snapshot.todayIST().equals(todayIST)
                && snapshot.serverToday().equals(LocalDate.now())
                && System.currentTimeMillis() - snapshot.loadedAtMillis() < MAX_AGE_MILLIS;
    }
}
