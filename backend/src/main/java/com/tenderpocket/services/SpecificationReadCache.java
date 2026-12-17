package com.tenderpocket.services;

import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Specification requirements already read from an uploaded document, kept for a few hours.
 *
 * When the document names products that are not yet in the tender's product list, the sheets are not
 * generated: the Tender Executive adds those products with their model numbers and uploads the same
 * document again. That second upload reuses what was read the first time instead of reading the whole
 * document (and calling the AI service) again.
 */
public final class SpecificationReadCache {

    private static final long TTL_MILLIS = 3 * 60 * 60 * 1000L;
    private static final int MAX_ENTRIES = 50;

    private record Entry(List<String[]> rows, long storedAt) {}

    private static final Map<String, Entry> ENTRIES = new ConcurrentHashMap<>();

    private SpecificationReadCache() {}

    /** The tender and the exact bytes of the uploaded document. */
    public static String key(String tenderId, byte[] document) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(document);
            return tenderId + ":" + HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            return tenderId + ":" + Arrays.hashCode(document) + ":" + document.length;
        }
    }

    /** A copy of the rows read earlier from this document, or null. */
    public static List<String[]> get(String key) {
        Entry entry = ENTRIES.get(key);
        if (entry == null) return null;
        if (System.currentTimeMillis() - entry.storedAt() > TTL_MILLIS) {
            ENTRIES.remove(key);
            return null;
        }
        return copy(entry.rows());
    }

    public static void put(String key, List<String[]> rows) {
        long now = System.currentTimeMillis();
        ENTRIES.entrySet().removeIf(e -> now - e.getValue().storedAt() > TTL_MILLIS);
        while (ENTRIES.size() >= MAX_ENTRIES) {
            ENTRIES.entrySet().stream().min(Comparator.comparingLong(e -> e.getValue().storedAt()))
                    .ifPresent(oldest -> ENTRIES.remove(oldest.getKey()));
        }
        ENTRIES.put(key, new Entry(copy(rows), now));
    }

    public static void remove(String key) {
        ENTRIES.remove(key);
    }

    private static List<String[]> copy(List<String[]> rows) {
        List<String[]> out = new ArrayList<>(rows.size());
        for (String[] row : rows) out.add(row == null ? null : row.clone());
        return out;
    }
}
