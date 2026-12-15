package com.tenderpocket.utils;

import com.tenderpocket.cache.TenderListSnapshot;
import com.tenderpocket.models.Tender;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Work Summary's assignment numbers and list, worked out on the server: the rules the page applied
 * in the browser (frontend/src/app/page.tsx) to every assigned tender it used to download.
 */
public final class AssignmentSummary {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final long STALE_AFTER_MILLIS = 3L * 24 * 60 * 60 * 1000;

    private AssignmentSummary() {}

    /** The four numbers at the top of Work Summary, over every assigned tender. */
    public record Numbers(int totalAssigned, String topAssigner, int topAssignerCount, int staleCount, int activeExecutives) {}

    /** A group of the "Group by Executive" or "Group by Assigner" view; {@code items} holds at most the group limit. */
    public record Group(String name, int count, List<Map<String, Object>> items) {}

    /** The assigned tenders: the ones with an executive. */
    public static List<TenderListSnapshot.Item> assigned(List<TenderListSnapshot.Item> items) {
        List<TenderListSnapshot.Item> assigned = new ArrayList<>();
        for (TenderListSnapshot.Item item : items) {
            String executive = item.tender().getMisExecutive();
            if (executive != null && !executive.isEmpty()) {
                assigned.add(item);
            }
        }
        return assigned;
    }

    public static Numbers numbers(List<TenderListSnapshot.Item> assigned, long nowMillis) {
        Map<String, Integer> byAssigner = new LinkedHashMap<>();
        Set<String> executives = new HashSet<>();
        int stale = 0;
        for (TenderListSnapshot.Item item : assigned) {
            Tender t = item.tender();
            executives.add(orDefault(t.getMisExecutive(), "Unassigned"));
            byAssigner.merge(orDefault(t.getAssignedBy(), "System/Default"), 1, Integer::sum);
            if (isStale(t, nowMillis)) {
                stale++;
            }
        }
        String top = "None";
        int topCount = 0;
        for (Map.Entry<String, Integer> entry : byAssigner.entrySet()) {
            if (entry.getValue() > topCount) {
                topCount = entry.getValue();
                top = entry.getKey();
            }
        }
        executives.remove("Unassigned");
        return new Numbers(assigned.size(), top, topCount, stale, executives.size());
    }

    /** Assigned for more than 3 days and still New. */
    public static boolean isStale(Tender t, long nowMillis) {
        if (!"New".equals(t.getStatus()) || t.getAssignedAt() == null || t.getAssignedAt().isEmpty()) {
            return false;
        }
        Long assignedAt = browserTime(t.getAssignedAt());
        return assignedAt != null && Math.abs(nowMillis - assignedAt) > STALE_AFTER_MILLIS;
    }

    /** The search box: ID, title, product, executive or assigner. Not trimmed, as on the page. */
    public static List<TenderListSnapshot.Item> search(List<TenderListSnapshot.Item> assigned, String query) {
        String q = query == null ? "" : query.toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return assigned;
        }
        List<TenderListSnapshot.Item> matching = new ArrayList<>();
        for (TenderListSnapshot.Item item : assigned) {
            Tender t = item.tender();
            if (lower(t.getId()).contains(q) || lower(t.getTitle()).contains(q)
                    || lower(t.getProductNameAsPerTender()).contains(q) || lower(t.getMisExecutive()).contains(q)
                    || lower(orDefault(t.getAssignedBy(), "system")).contains(q)) {
                matching.add(item);
            }
        }
        return matching;
    }

    /** The flat table's order: id, title, mis_executive, assigned_by or assigned_at (the default). Stable. */
    public static List<TenderListSnapshot.Item> sorted(List<TenderListSnapshot.Item> items, String field, String order) {
        Comparator<TenderListSnapshot.Item> comparator = switch (field == null ? "" : field) {
            case "id" -> Comparator.comparing(text(t -> t.getId() == null ? "" : t.getId()));
            case "title" -> Comparator.comparing(text(t -> lower(firstNonEmpty(t.getProductNameAsPerTender(), t.getTitle()))));
            case "mis_executive" -> Comparator.comparing(text(t -> lower(t.getMisExecutive())));
            case "assigned_by" -> Comparator.comparing(text(t -> lower(orDefault(t.getAssignedBy(), "system"))));
            default -> {
                // Each date is read once, not at every comparison.
                Map<TenderListSnapshot.Item, Long> times = new java.util.IdentityHashMap<>();
                for (TenderListSnapshot.Item item : items) {
                    String at = item.tender().getAssignedAt();
                    Long time = at == null || at.isEmpty() ? null : browserTime(at);
                    times.put(item, time == null ? 0 : time);
                }
                yield Comparator.comparingLong(times::get);
            }
        };
        List<TenderListSnapshot.Item> sorted = new ArrayList<>(items);
        sorted.sort("asc".equals(order) ? comparator : comparator.reversed());
        return sorted;
    }

    /** Groups by executive ({@code byExecutive}) or by assigner, in order of first appearance. */
    public static List<Group> groups(List<TenderListSnapshot.Item> items, boolean byExecutive, int itemsPerGroup) {
        Map<String, List<Map<String, Object>>> shownItems = new LinkedHashMap<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (TenderListSnapshot.Item item : items) {
            Tender t = item.tender();
            String key = byExecutive ? orDefault(t.getMisExecutive(), "Unassigned") : orDefault(t.getAssignedBy(), "system");
            counts.merge(key, 1, Integer::sum);
            List<Map<String, Object>> list = shownItems.computeIfAbsent(key, k -> new ArrayList<>());
            if (list.size() < itemsPerGroup) {
                list.add(card(t));
            }
        }
        List<Group> groups = new ArrayList<>(counts.size());
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            groups.add(new Group(entry.getKey(), entry.getValue(), shownItems.get(entry.getKey())));
        }
        return groups;
    }

    /**
     * More tenders of one group, from {@code offset}: a card lists its first tenders and loads the
     * rest as it is scrolled, in the same order.
     */
    public static List<Map<String, Object>> groupItems(List<TenderListSnapshot.Item> items, boolean byExecutive,
                                                       String name, int offset, int limit) {
        List<Map<String, Object>> cards = new ArrayList<>();
        int seen = 0;
        for (TenderListSnapshot.Item item : items) {
            Tender t = item.tender();
            String key = byExecutive ? orDefault(t.getMisExecutive(), "Unassigned") : orDefault(t.getAssignedBy(), "system");
            if (!key.equals(name) || seen++ < offset) {
                continue;
            }
            cards.add(card(t));
            if (cards.size() >= limit) {
                break;
            }
        }
        return cards;
    }

    /** The fields a grouped card shows, named as in the tender list. */
    private static Map<String, Object> card(Tender t) {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("id", t.getId());
        card.put("title", t.getTitle());
        card.put("product_name_as_per_tender", t.getProductNameAsPerTender());
        card.put("mis_executive", t.getMisExecutive());
        card.put("assigned_by", t.getAssignedBy());
        card.put("assigned_at", t.getAssignedAt());
        card.put("status", t.getStatus());
        return card;
    }

    /**
     * The time the browser reads from a stored date: ISO date-times without an offset and
     * "YYYY-MM-DD HH:MM:SS" are Indian time, a date alone is UTC midnight. Null when it reads none.
     */
    static Long browserTime(String value) {
        String v = value.trim();
        try { // the stored form: no offset
            return LocalDateTime.parse(v.replace(' ', 'T')).atZone(IST).toInstant().toEpochMilli();
        } catch (DateTimeParseException ignored) {
        }
        try {
            return OffsetDateTime.parse(v).toInstant().toEpochMilli();
        } catch (DateTimeParseException ignored) {
        }
        try {
            return Instant.parse(v).toEpochMilli();
        } catch (DateTimeParseException ignored) {
        }
        try {
            return LocalDate.parse(v).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        } catch (DateTimeParseException ignored) {
        }
        return null;
    }

    private static Function<TenderListSnapshot.Item, String> text(Function<Tender, String> field) {
        return item -> field.apply(item.tender());
    }

    private static String orDefault(String value, String whenEmpty) {
        return value == null || value.isEmpty() ? whenEmpty : value;
    }

    private static String firstNonEmpty(String first, String second) {
        return first != null && !first.isEmpty() ? first : second;
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
