package com.tenderpocket.cache;

import com.tenderpocket.models.Tender;
import com.tenderpocket.repositories.TenderRepository;
import com.tenderpocket.services.TenderStatusResolver;
import com.tenderpocket.utils.TenderDateSort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The tender list must always equal what reading every tender again would give, whatever order
 * tenders are created, changed and deleted in, and however many requests read it at the same time.
 *
 * The repository here is a small in-memory table. A "save" changes the table first and then records
 * the change in {@link DataVersion}, in the same order as a real commit followed by its after-commit
 * callback.
 */
class TenderListSnapshotTest {

    private static final String TODAY = ZonedDateTime.now(ZoneId.of("Asia/Kolkata")).toLocalDate().toString();
    private static final String[] STATUSES = {null, "Issued", "New", "Participating", "Filed", "Awarded", "Not Awarded", "Not Participating"};

    /** The "database table": tender rows by ID, in ID order. */
    private final ConcurrentSkipListMap<String, Tender> table = new ConcurrentSkipListMap<>();
    private final AtomicInteger everythingReads = new AtomicInteger();
    private final AtomicInteger fullTableReads = new AtomicInteger();
    private final List<Set<String>> readsById = java.util.Collections.synchronizedList(new ArrayList<>());
    /** Runs once after the next batch of rows has been read, before it is returned. */
    private final AtomicReference<Runnable> afterNextBatchRead = new AtomicReference<>();
    private final AtomicBoolean failNextReadById = new AtomicBoolean();

    private TenderRepository repository;
    private TenderListSnapshot list;

    @BeforeEach
    void setUp() {
        DataVersion.drainChangedTenderIds(); // left over from other tests in the same JVM

        repository = mock(TenderRepository.class);
        when(repository.findListBatch(any())).thenAnswer(call -> batch(null, call.getArgument(0)));
        when(repository.findListBatchAfter(anyString(), any())).thenAnswer(call -> batch(call.getArgument(0), call.getArgument(1)));
        when(repository.findAllById(any())).thenAnswer(call -> {
            if (failNextReadById.compareAndSet(true, false)) {
                throw new IllegalStateException("database not reachable");
            }
            Set<String> ids = new HashSet<>();
            List<Tender> rows = new ArrayList<>();
            for (String id : call.<Iterable<String>>getArgument(0)) {
                ids.add(id);
                Tender row = table.get(id);
                if (row != null) rows.add(copyOf(row));
            }
            readsById.add(ids);
            return rows;
        });
        when(repository.findAll()).thenAnswer(call -> {
            fullTableReads.incrementAndGet();
            List<Tender> rows = new ArrayList<>();
            for (Tender row : table.values()) rows.add(copyOf(row));
            return rows;
        });

        list = newList(true);
    }

    private TenderListSnapshot newList(boolean incremental) {
        TenderListSnapshot snapshot = new TenderListSnapshot();
        ReflectionTestUtils.setField(snapshot, "tenderRepository", repository);
        ReflectionTestUtils.setField(snapshot, "incremental", incremental);
        ReflectionTestUtils.setField(snapshot, "verifyRefresh", true);
        return snapshot;
    }

    private List<Tender> batch(String afterId, Pageable page) {
        if (afterId == null) everythingReads.incrementAndGet();
        List<Tender> rows = new ArrayList<>();
        for (Tender row : (afterId == null ? table : table.tailMap(afterId, false)).values()) {
            if (rows.size() == page.getPageSize()) break;
            rows.add(copyOf(row));
        }
        Runnable hook = afterNextBatchRead.getAndSet(null);
        if (hook != null) hook.run();
        return rows;
    }

    // ── the table ────────────────────────────────────────────────────────────────────────

    private static Tender copyOf(Tender row) {
        Tender copy = new Tender();
        BeanUtils.copyProperties(row, copy);
        return copy;
    }

    private static Tender tender(String id, Random random) {
        Tender t = new Tender();
        t.setId(id);
        t.setTitle("Tender " + id + " v" + random.nextInt(1_000_000));
        t.setStatus(STATUSES[random.nextInt(STATUSES.length)]);
        t.setDueDate(LocalDate.parse(TODAY).plusDays(random.nextInt(11) - 5) + " 17:00:00");
        t.setScrapedAt(LocalDate.parse(TODAY).minusDays(random.nextInt(10)) + "T10:00:00Z");
        t.setPublishDate(LocalDate.parse(TODAY).minusDays(random.nextInt(10)).toString());
        t.setMisExecutive(random.nextInt(3) == 0 ? null : "exec" + random.nextInt(4));
        t.setEstimatedCost(random.nextInt(5) == 0 ? null : (double) random.nextInt(1_000_000));
        t.setLocation("Location " + random.nextInt(20));
        t.setAiDetailsSummary("a long summary the list leaves out");
        t.setLossReason("left out too");
        return t;
    }

    /** A committed save made through the application. */
    private void save(Tender row) {
        table.put(row.getId(), copyOf(row));
        DataVersion.tenderDataChangedAfterCommit(row.getId(), true, row.getId());
    }

    /** A committed delete made through the application. */
    private void delete(String id) {
        table.remove(id);
        DataVersion.tenderDataChangedAfterCommit(id, true, id);
    }

    private void fill(int count, Random random) {
        for (int i = 0; i < count; i++) {
            String id = String.format("T%06d", i);
            table.put(id, tender(id, random));
        }
    }

    // ── comparing the list with the table ────────────────────────────────────────────────

    private static Map<String, TenderListSnapshot.Item> byId(List<TenderListSnapshot.Item> items) {
        Map<String, TenderListSnapshot.Item> map = new HashMap<>();
        for (TenderListSnapshot.Item item : items) {
            assertNull(map.put(item.tender().getId(), item), "tender listed twice: " + item.tender().getId());
        }
        return map;
    }

    /** The list must be exactly what reading the whole table again would give. */
    private void assertListMatchesTable(List<TenderListSnapshot.Item> items, String today) {
        Map<String, TenderListSnapshot.Item> listed = byId(items);
        assertEquals(table.keySet(), listed.keySet(), "tenders in the list");
        for (Tender row : table.values()) {
            TenderListSnapshot.Item item = listed.get(row.getId());
            Tender expected = TenderListSnapshot.summaryCopy(row);
            expected.setStatus(TenderStatusResolver.resolve(row, today));
            assertTrue(TenderListSnapshot.sameFields(expected, item.tender()), "fields of tender " + row.getId());
            assertEquals(row.getStatus(), item.storedStatus(), "stored status of tender " + row.getId());
            assertEquals(TenderDateSort.key(row.getScrapedAt()), item.scrapedAtKey());
            assertEquals(TenderDateSort.key(row.getDueDate()), item.dueDateKey());
            assertNull(item.tender().getAiDetailsSummary());
            assertNull(item.tender().getLossReason());
        }
    }

    // ── tests ────────────────────────────────────────────────────────────────────────────

    @Test
    void everyChangeGivesTheSameListAsReadingEverythingAgain() {
        Random random = new Random(20261206);
        fill(200, random);
        assertListMatchesTable(list.items(TODAY), TODAY);

        int nextNewId = 200;
        for (int step = 0; step < 2_000; step++) {
            int changes = 1 + random.nextInt(4); // several saves can land between two reads
            for (int i = 0; i < changes; i++) {
                int kind = random.nextInt(10);
                if (kind < 6 && !table.isEmpty()) {            // update
                    String id = randomId(random);
                    save(tender(id, random));
                } else if (kind < 8) {                          // create
                    String id = String.format("T%06d", nextNewId++);
                    save(tender(id, random));
                } else if (!table.isEmpty()) {                  // delete
                    delete(randomId(random));
                }
            }
            if (random.nextInt(3) > 0) {
                assertListMatchesTable(list.items(TODAY), TODAY);
            }
        }
        assertListMatchesTable(list.items(TODAY), TODAY);
        assertEquals(1, everythingReads.get(), "the whole table is read once, at the first request");
    }

    private String randomId(Random random) {
        List<String> ids = new ArrayList<>(table.keySet());
        return ids.get(random.nextInt(ids.size()));
    }

    @Test
    void everyTenderIsReadInBatches() {
        fill(TenderListSnapshot.LOAD_BATCH_SIZE * 2 + 137, new Random(1));
        List<TenderListSnapshot.Item> items = list.items(TODAY);
        assertEquals(TenderListSnapshot.LOAD_BATCH_SIZE * 2 + 137, items.size());
        assertListMatchesTable(items, TODAY);
    }

    @Test
    void aSaveReadsOnlyThatTender() {
        Random random = new Random(2);
        fill(50, random);
        List<TenderListSnapshot.Item> before = list.items(TODAY);
        assertSame(before, list.items(TODAY), "nothing changed: the same list is returned");

        Tender changed = tender("T000007", random);
        changed.setTitle("Changed title");
        save(changed);

        List<TenderListSnapshot.Item> after = list.items(TODAY);
        assertEquals("Changed title", byId(after).get("T000007").tender().getTitle());
        assertEquals(List.of(Set.of("T000007")), readsById, "only the saved tender is read again");
        assertEquals(1, everythingReads.get());
        // Every other tender keeps the same shared item.
        assertSame(byId(before).get("T000008"), byId(after).get("T000008"));
        // The list handed out earlier is not modified.
        assertTrue(byId(before).get("T000007").tender().getTitle().startsWith("Tender T000007"));
    }

    @Test
    void approvalsAndCommentsDoNotTouchTheList() {
        fill(20, new Random(3));
        List<TenderListSnapshot.Item> before = list.items(TODAY);

        DataVersion.tenderDataChangedAfterCommit(null, true, null);   // an approval request
        DataVersion.tenderDataChangedAfterCommit(null, false, null);  // a comment

        assertSame(before, list.items(TODAY));
        assertTrue(readsById.isEmpty());
        assertEquals(1, everythingReads.get());
    }

    @Test
    void aNewDayResolvesStatusesWithoutReadingTheDatabase() {
        Tender dueToday = new Tender();
        dueToday.setId("DUE");
        dueToday.setStatus("Participating");
        dueToday.setDueDate(TODAY + " 17:00:00");
        dueToday.setMisExecutive("exec1");
        table.put("DUE", dueToday);
        Tender won = new Tender();
        won.setId("WON");
        won.setStatus("Awarded");
        won.setDueDate(TODAY + " 17:00:00");
        table.put("WON", won);

        Map<String, TenderListSnapshot.Item> today = byId(list.items(TODAY));
        assertEquals("Participating", today.get("DUE").tender().getStatus());

        String tomorrow = LocalDate.parse(TODAY).plusDays(1).toString();
        Map<String, TenderListSnapshot.Item> nextDay = byId(list.items(tomorrow));
        assertEquals("Missed Deadline", nextDay.get("DUE").tender().getStatus());
        assertEquals("Participating", nextDay.get("DUE").storedStatus());
        assertEquals("Won", nextDay.get("WON").tender().getStatus());
        assertSame(today.get("WON"), nextDay.get("WON"), "a tender whose status stays the same keeps its item");
        assertEquals("Participating", today.get("DUE").tender().getStatus(), "the earlier list is not modified");
        assertListMatchesTable(list.items(tomorrow), tomorrow);

        assertEquals(1, everythingReads.get(), "no database read for the new day");
        assertTrue(readsById.isEmpty());
    }

    @Test
    void theBackgroundRefreshPicksUpRowsEditedInTheDatabase() {
        Random random = new Random(4);
        fill(30, random);
        list.items(TODAY);

        // Edited, added and removed directly in the database: nothing is recorded in DataVersion.
        Tender edited = copyOf(table.get("T000003"));
        edited.setTitle("Edited by hand");
        table.put("T000003", edited);
        table.put("T000900", tender("T000900", random));
        table.remove("T000010");

        assertTrue(byId(list.items(TODAY)).get("T000003").tender().getTitle().startsWith("Tender T000003"),
                "not visible before the refresh");
        list.refreshInBackground();

        List<TenderListSnapshot.Item> items = list.items(TODAY);
        assertEquals("Edited by hand", byId(items).get("T000003").tender().getTitle());
        assertListMatchesTable(items, TODAY);
    }

    @Test
    void theBackgroundRefreshKeepsChangesSavedWhileItWasReading() {
        Random random = new Random(5);
        fill(30, random);
        list.items(TODAY);

        // While the refresh holds the rows it has just read (now out of date), three tenders are saved
        // through the application. A request applies two of them to the list in memory; the third is
        // still waiting when the refresh finishes.
        afterNextBatchRead.set(() -> {
            Tender changed = copyOf(table.get("T000005"));
            changed.setTitle("Saved during the refresh");
            save(changed);
            delete("T000006");
            list.items(TODAY);
            Tender late = copyOf(table.get("T000007"));
            late.setTitle("Saved just before the swap");
            save(late);
        });
        list.refreshInBackground();

        List<TenderListSnapshot.Item> items = list.items(TODAY);
        Map<String, TenderListSnapshot.Item> listed = byId(items);
        assertEquals("Saved during the refresh", listed.get("T000005").tender().getTitle());
        assertNull(listed.get("T000006"));
        assertEquals("Saved just before the swap", listed.get("T000007").tender().getTitle());
        assertListMatchesTable(items, TODAY);
        assertEquals(2, everythingReads.get());
    }

    @Test
    void aChangeThatDoesNotNameItsTendersReadsEverythingAgain() {
        Random random = new Random(6);
        fill(30, random);
        list.items(TODAY);

        Tender edited = copyOf(table.get("T000001"));
        edited.setRefNo("GEM/2026/B/1234567");
        table.put("T000001", edited);
        DataVersion.tenderDataChanged();

        List<TenderListSnapshot.Item> items = list.items(TODAY);
        assertEquals("GEM/2026/B/1234567", byId(items).get("T000001").tender().getRefNo());
        assertListMatchesTable(items, TODAY);
        assertEquals(2, everythingReads.get());
    }

    @Test
    void aJpqlUpdateOfOneTenderReadsOnlyThatTender() {
        fill(30, new Random(7));
        list.items(TODAY);

        Tender edited = copyOf(table.get("T000002"));
        edited.setRefNo("ORG-42");
        table.put("T000002", edited);
        DataVersion.tenderChanged("T000002");

        assertEquals("ORG-42", byId(list.items(TODAY)).get("T000002").tender().getRefNo());
        assertEquals(List.of(Set.of("T000002")), readsById);
        assertEquals(1, everythingReads.get());
    }

    @Test
    void aFailedReadIsTriedAgainOnTheNextRequest() {
        Random random = new Random(8);
        fill(30, random);
        list.items(TODAY);

        Tender changed = copyOf(table.get("T000004"));
        changed.setTitle("Saved while the database was failing");
        save(changed);
        failNextReadById.set(true);

        assertThrows(IllegalStateException.class, () -> list.items(TODAY));
        List<TenderListSnapshot.Item> items = list.items(TODAY);
        assertEquals("Saved while the database was failing", byId(items).get("T000004").tender().getTitle());
        assertListMatchesTable(items, TODAY);
    }

    @Test
    void manySaversAndReadersAtOnceLoseNothing() throws Exception {
        fill(300, new Random(9));
        list.items(TODAY);

        int savers = 4, readers = 4;
        ExecutorService pool = Executors.newFixedThreadPool(savers + readers + 1);
        CountDownLatch start = new CountDownLatch(1);
        AtomicBoolean saving = new AtomicBoolean(true);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        List<java.util.concurrent.Future<?>> saverTasks = new ArrayList<>();

        for (int s = 0; s < savers; s++) {
            int saver = s;
            saverTasks.add(pool.submit(() -> {
                Random random = new Random(100 + saver);
                try {
                    start.await();
                    for (int i = 0; i < 1_500; i++) {
                        // Each saver owns its own tenders, as two people rarely save the same tender at the same instant.
                        String id = String.format("T%06d", saver * 1000 + random.nextInt(120));
                        if (random.nextInt(6) == 0) delete(id); else save(tender(id, random));
                    }
                } catch (Throwable t) {
                    failure.compareAndSet(null, t);
                }
            }));
        }
        for (int r = 0; r < readers; r++) {
            pool.submit(() -> {
                try {
                    start.await();
                    while (saving.get()) {
                        byId(list.items(TODAY)); // fails if a tender is listed twice
                    }
                } catch (Throwable t) {
                    failure.compareAndSet(null, t);
                }
            });
        }
        pool.submit(() -> {
            try {
                start.await();
                while (saving.get()) {
                    list.refreshInBackground();
                    Thread.sleep(5);
                }
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            }
        });

        start.countDown();
        for (java.util.concurrent.Future<?> task : saverTasks) task.get(60, TimeUnit.SECONDS);
        saving.set(false);
        pool.shutdown();
        assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS));
        assertNull(failure.get(), () -> "a thread failed: " + failure.get());

        assertListMatchesTable(list.items(TODAY), TODAY);
    }

    @Test
    void rebuildOnChangeModeReadsTheWholeTableAfterEveryChange() {
        TenderListSnapshot rebuilt = newList(false);
        Random random = new Random(10);
        fill(20, random);

        assertListMatchesTable(rebuilt.items(TODAY), TODAY);
        assertEquals(1, fullTableReads.get());

        save(tender("T000001", random));
        assertListMatchesTable(rebuilt.items(TODAY), TODAY);
        assertEquals(2, fullTableReads.get());

        DataVersion.tenderDataChangedAfterCommit(null, false, null); // a comment rebuilds it too, as before
        rebuilt.items(TODAY);
        assertEquals(3, fullTableReads.get());
        assertEquals(0, everythingReads.get(), "the batch read is not used in this mode");
        assertNotNull(rebuilt.items(TODAY));
    }
}
