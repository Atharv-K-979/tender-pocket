package com.tenderpocket.cache;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Change counters for the data that the read caches depend on.
 *
 * Every committed insert, update or delete of a tracked entity (see {@link DataChangeListener})
 * increments a counter. For tenders the changed ID is recorded as well, so the tender list can read
 * just that tender again instead of every tender. A cache entry remembers the counter value it was built under and is
 * rebuilt as soon as the value moves on, so a cached read never shows data older than the last
 * committed change made through the application.
 *
 * The increment happens after the transaction commits: a reader that sees the new value is then
 * guaranteed to also see the new rows. Changes that are rolled back do not count.
 */
public final class DataVersion {

    private DataVersion() {}

    /** Tenders, approval requests and comments. */
    private static final AtomicLong TENDER_DATA = new AtomicLong();

    /** User accounts. */
    private static final AtomicLong USERS = new AtomicLong();

    /**
     * Tender rows only (not approval requests or comments). The tender list compares this counter to
     * know whether it has applied every committed tender change.
     */
    private static final AtomicLong TENDERS = new AtomicLong();

    /** IDs of the tenders changed since the tender list last took them (see {@link #drainChangedTenderIds()}). */
    private static final Set<String> CHANGED_TENDER_IDS = ConcurrentHashMap.newKeySet();

    /** Tender changes whose IDs are not known (bulk statements): the tender list reads every tender again. */
    private static final AtomicLong UNKNOWN_TENDER_CHANGES = new AtomicLong();

    /** Called after a committed change to a tender or an approval request. */
    private static final List<Runnable> WORKFLOW_LISTENERS = new CopyOnWriteArrayList<>();

    /** True while the current thread runs work whose own changes must not notify the workflow listeners. */
    private static final ThreadLocal<Boolean> QUIET = ThreadLocal.withInitial(() -> Boolean.FALSE);

    public static long tenderData() {
        return TENDER_DATA.get();
    }

    public static long users() {
        return USERS.get();
    }

    /** Goes up after every committed insert, update or delete of a tender row. */
    public static long tenders() {
        return TENDERS.get();
    }

    /** Goes up after a tender change that did not say which tenders it changed. */
    public static long unknownTenderChanges() {
        return UNKNOWN_TENDER_CHANGES.get();
    }

    /**
     * Takes the IDs of the tenders changed since the last call. A caller that reads those tenders from
     * the database after this call sees every change recorded so far: an ID is recorded only after its
     * change has committed.
     */
    public static Set<String> drainChangedTenderIds() {
        Set<String> ids = new HashSet<>();
        for (Iterator<String> it = CHANGED_TENDER_IDS.iterator(); it.hasNext(); ) {
            ids.add(it.next());
            it.remove();
        }
        return ids;
    }

    /** Puts IDs back after the read that should have applied them failed, so the next read tries again. */
    public static void requeueChangedTenderIds(Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        CHANGED_TENDER_IDS.addAll(ids);
        TENDERS.incrementAndGet();
    }

    /** Registers a callback run after every committed tender or approval-request change. */
    public static void onWorkflowChange(Runnable listener) {
        WORKFLOW_LISTENERS.add(listener);
    }

    /**
     * Marks tender data as changed right now, without saying which tenders: the tender list reads every
     * tender again. For writes that bypass JPA entity events and touch many rows; call it after the
     * update has committed. When the changed tender is known, call {@link #tenderChanged(String)} instead.
     */
    public static void tenderDataChanged() {
        TENDER_DATA.incrementAndGet();
        UNKNOWN_TENDER_CHANGES.incrementAndGet();
        TENDERS.incrementAndGet();
        notifyWorkflowListeners();
    }

    /**
     * Marks one tender as changed right now. For writes that bypass JPA entity events (a JPQL update of
     * one tender); call it after the update has committed.
     */
    public static void tenderChanged(String tenderId) {
        if (tenderId == null) {
            tenderDataChanged();
            return;
        }
        TENDER_DATA.incrementAndGet();
        recordChangedTender(tenderId);
        notifyWorkflowListeners();
    }

    /** Runs the task on this thread without notifying the workflow listeners about its own changes. */
    public static void runQuietly(Runnable task) {
        boolean previous = QUIET.get();
        QUIET.set(Boolean.TRUE);
        try {
            task.run();
        } finally {
            QUIET.set(previous);
        }
    }

    /**
     * @param tenderId       the changed tender's ID, or null when the changed row is not a tender
     *                       (an approval request or a comment)
     * @param workflowEntity true for a tender or an approval request
     */
    static void tenderDataChangedAfterCommit(String tenderId, boolean workflowEntity) {
        afterCommit(() -> {
            TENDER_DATA.incrementAndGet();
            if (tenderId != null) {
                recordChangedTender(tenderId);
            }
            if (workflowEntity) {
                notifyWorkflowListeners();
            }
        });
    }

    /**
     * The ID is recorded before the counter moves. A reader that sees the new counter value therefore
     * always finds the ID, and a reader that takes the ID first only repeats a harmless check later.
     */
    private static void recordChangedTender(String tenderId) {
        CHANGED_TENDER_IDS.add(tenderId);
        TENDERS.incrementAndGet();
    }

    static void usersChangedAfterCommit() {
        afterCommit(USERS::incrementAndGet);
    }

    private static void notifyWorkflowListeners() {
        if (Boolean.TRUE.equals(QUIET.get())) {
            return;
        }
        for (Runnable listener : WORKFLOW_LISTENERS) {
            try {
                listener.run();
            } catch (RuntimeException e) {
                System.err.println("[DataVersion] Workflow change listener failed: " + e.getMessage());
            }
        }
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
