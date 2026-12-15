package com.tenderpocket.cache;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TtlCacheTest {

    @Test
    void manyCallersAtOnceComputeTheValueOnlyOnce() throws Exception {
        TtlCache<String, String> cache = new TtlCache<>(60_000, 10);
        AtomicInteger computations = new AtomicInteger();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<String>> results = new ArrayList<>();
            results.add(pool.submit(() -> cache.get("all", () -> {
                computations.incrementAndGet();
                started.countDown();
                await(release);
                return "numbers";
            })));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            for (int i = 0; i < 7; i++) {
                results.add(pool.submit(() -> cache.get("all", () -> {
                    computations.incrementAndGet();
                    return "computed again";
                })));
            }
            Thread.sleep(200); // the other callers are now waiting for the first computation
            release.countDown();
            for (Future<String> result : results) {
                assertEquals("numbers", result.get(5, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, computations.get());
    }

    @Test
    void differentKeysAreComputedSideBySide() throws Exception {
        TtlCache<String, String> cache = new TtlCache<>(60_000, 10);
        CountDownLatch bothStarted = new CountDownLatch(2);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> first = pool.submit(() -> cache.get("executive|a", () -> {
                bothStarted.countDown();
                await(bothStarted);
                return "a";
            }));
            Future<String> second = pool.submit(() -> cache.get("executive|b", () -> {
                bothStarted.countDown();
                await(bothStarted);
                return "b";
            }));
            assertEquals("a", first.get(5, TimeUnit.SECONDS));
            assertEquals("b", second.get(5, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aFailureReachesEveryWaitingCallerAndTheNextCallTriesAgain() throws Exception {
        TtlCache<String, String> cache = new TtlCache<>(60_000, 10);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> failing = pool.submit(() -> cache.get("all", () -> {
                started.countDown();
                await(release);
                throw new IllegalStateException("database not reachable");
            }));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            Future<String> waiting = pool.submit(() -> cache.get("all", () -> "must not run"));
            Thread.sleep(200);
            release.countDown();

            for (Future<String> result : List.of(failing, waiting)) {
                Exception e = assertThrows(Exception.class, () -> result.get(5, TimeUnit.SECONDS));
                assertInstanceOf(IllegalStateException.class, e.getCause());
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals("fresh", cache.get("all", () -> "fresh"));
    }

    @Test
    void aValueMarkedNotToKeepIsComputedAgainNextTime() {
        TtlCache<String, String> cache = new TtlCache<>(60_000, 10);
        AtomicInteger computations = new AtomicInteger();

        assertEquals("partial", cache.getComputed("all", () -> {
            computations.incrementAndGet();
            return new TtlCache.Computed<>("partial", false);
        }));
        assertEquals("complete", cache.getComputed("all", () -> {
            computations.incrementAndGet();
            return new TtlCache.Computed<>("complete", true);
        }));
        assertEquals("complete", cache.getComputed("all", () -> {
            computations.incrementAndGet();
            return new TtlCache.Computed<>("not asked for", true);
        }));
        assertEquals(2, computations.get());
    }

    @Test
    void aValueIsKeptUntilItExpiresOrItsVersionChanges() throws Exception {
        TtlCache<String, String> cache = new TtlCache<>(100, 10);

        assertEquals("v1", cache.get("all", 1L, () -> "v1"));
        assertEquals("v1", cache.get("all", 1L, () -> "not asked for"));
        assertEquals("v2", cache.get("all", 2L, () -> "v2"));
        Thread.sleep(150);
        assertEquals("later", cache.get("all", 2L, () -> "later"));
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
