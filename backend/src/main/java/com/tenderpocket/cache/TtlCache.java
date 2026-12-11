package com.tenderpocket.cache;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * A small in-memory cache whose entries expire after a fixed time.
 *
 * Used for shared read results that may be a few minutes old (analytics, statistics, user lists).
 * Entries are keyed by whatever the result depends on, such as the caller's role or username.
 *
 * Only one computation runs at a time for a key: a caller that asks while the value is being
 * computed waits for that result instead of computing it again. Without this, every user who
 * arrived just after an entry expired started the same heavy computation at the same moment.
 */
public final class TtlCache<K, V> {

    private record Entry<V>(V value, long expiresAtMillis, long version) {}

    /** A computation in progress, for one key and version. */
    private record Pending<K>(K key, long version) {}

    /**
     * A computed value and whether it may be kept. A result built after a failed query (shown as
     * empty) must not be kept, so the next request tries again instead of showing it for minutes.
     */
    public record Computed<V>(V value, boolean cacheable) {}

    private final long ttlMillis;
    private final int maxEntries;
    private final Map<K, Entry<V>> entries = new ConcurrentHashMap<>();
    private final Map<Pending<K>, CompletableFuture<V>> inProgress = new ConcurrentHashMap<>();

    public TtlCache(long ttlMillis, int maxEntries) {
        this.ttlMillis = ttlMillis;
        this.maxEntries = maxEntries;
    }

    /** Returns the cached value, or computes, stores and returns a new one when missing or expired. */
    public V get(K key, Supplier<V> loader) {
        return get(key, 0L, loader);
    }

    /**
     * As {@link #get(Object, Supplier)}, but an entry stored under a different {@code version} also
     * counts as expired.
     */
    public V get(K key, long version, Supplier<V> loader) {
        return getComputed(key, version, () -> new Computed<>(loader.get(), true));
    }

    /** As {@link #get(Object, Supplier)}, but the loader says whether its result may be kept. */
    public V getComputed(K key, Supplier<Computed<V>> loader) {
        return getComputed(key, 0L, loader);
    }

    /** As {@link #getComputed(Object, Supplier)}, but an entry stored under a different {@code version} also counts as expired. */
    public V getComputed(K key, long version, Supplier<Computed<V>> loader) {
        V cached = fresh(key, version);
        if (cached != null) {
            return cached;
        }
        Pending<K> pending = new Pending<>(key, version);
        CompletableFuture<V> mine = new CompletableFuture<>();
        CompletableFuture<V> running = inProgress.putIfAbsent(pending, mine);
        if (running != null) {
            return awaitResult(running);
        }
        try {
            // Another caller may have stored a value between the first look and taking the slot.
            V value = fresh(key, version);
            if (value == null) {
                Computed<V> computed = loader.get();
                value = computed.value();
                if (value != null && computed.cacheable()) {
                    store(key, value, version);
                }
            }
            mine.complete(value);
            return value;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inProgress.remove(pending, mine);
        }
    }

    private V fresh(K key, long version) {
        Entry<V> entry = entries.get(key);
        if (entry != null && entry.expiresAtMillis() > System.currentTimeMillis() && entry.version() == version) {
            return entry.value();
        }
        return null;
    }

    private void store(K key, V value, long version) {
        long now = System.currentTimeMillis();
        if (entries.size() >= maxEntries) {
            entries.entrySet().removeIf(e -> e.getValue().expiresAtMillis() <= now);
            if (entries.size() >= maxEntries) {
                entries.clear();
            }
        }
        entries.put(key, new Entry<>(value, now + ttlMillis, version));
    }

    /** Waits for another caller's computation; its failure is this caller's failure too. */
    private static <V> V awaitResult(CompletableFuture<V> running) {
        try {
            return running.join();
        } catch (CompletionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) throw runtime;
            if (cause instanceof Error error) throw error;
            throw e;
        }
    }

    public void clear() {
        entries.clear();
    }
}
