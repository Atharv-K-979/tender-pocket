package com.tenderpocket.utils;

import com.tenderpocket.cache.TenderListSnapshot;
import com.tenderpocket.models.Tender;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Status page, worked out on the server: the count on every card and one page of tenders for
 * the selected card, search, alert filter and sort. The rules are the ones the page applied in the
 * browser (frontend/src/app/components/StatusDashboard.tsx) to the whole tender list it used to
 * download.
 */
public final class StatusBoard {

    /** Card keys, in the order the page shows them. */
    public static final List<String> CARD_KEYS = List.of(
            "TOTAL",
            "STAGE_1_ASSIGNMENT", "STAGE_2_TECH_SPEC", "STAGE_3_BID_PREP", "STAGE_4_EMD",
            "STAGE_5_DUAL_TRACK", "STAGE_6_SUBMISSION", "BROCHURE_PENDING",
            "STAGE_7_EVALUATION", "STATUS_WON", "STATUS_LOST", "STATUS_NOT_PARTICIPATING", "STATUS_SKIPPED");

    private static final double HIGH_VALUE = 10_000_000; // 1 Crore

    /** The browser reads "YYYY", "YYYY-MM" and "YYYY-MM-DD" (day 01 to 31 in any month) followed by a time. */
    private static final Pattern BROWSER_DATE = Pattern.compile("(\\d{4})(?:-(\\d{2})(?:-(\\d{2}))?)?");

    private StatusBoard() {}

    /** One page of the board. */
    public record Result(Map<String, Integer> counts, int actionRequired, int total, int page, int totalPages,
                         List<TenderListSnapshot.Item> tenders) {}

    /** A tender with the stage and alert flags the page filters by. */
    record Row(TenderListSnapshot.Item item, TenderPipelineStage stage, boolean closingSoon, boolean closing3Days,
               boolean closingToday, boolean highValue, boolean needsAction) {}

    /**
     * @param items        the tenders the page shows, in list order (the caller's scope and list filters applied)
     * @param role         the caller's role
     * @param seesTpcPrice whether the caller's role sees the TPC purchase price (the stage depends on it)
     * @param todayIST     today in India, YYYY-MM-DD
     * @param card         selected card key; empty or unknown: none
     * @param category     ALL, PIPELINE, OUTCOMES, OVERVIEW or ACTION_REQUIRED
     * @param query        the page's search box
     * @param urgency      action_required, today, 3days, 7days or high_value; empty: none
     * @param sortBy       due_date, estimated_cost or scraped_at
     * @param order        asc or desc
     * @param page         1-based page, moved into range
     * @param pageSize     tenders per page
     */
    public static Result build(List<TenderListSnapshot.Item> items, String role, boolean seesTpcPrice, String todayIST,
                               String card, String category, String query, String urgency,
                               String sortBy, String order, int page, int pageSize) {
        LocalDate today = LocalDate.parse(todayIST);
        List<Row> rows = new ArrayList<>(items.size());
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String key : CARD_KEYS) {
            counts.put(key, 0);
        }
        int actionRequired = 0;
        for (TenderListSnapshot.Item item : items) {
            Row row = row(item, role, seesTpcPrice, todayIST, today);
            rows.add(row);
            for (String key : CARD_KEYS) {
                if (inCard(row, key)) {
                    counts.merge(key, 1, Integer::sum);
                }
            }
            if (row.needsAction()) {
                actionRequired++;
            }
        }

        String selectedCard = card != null && CARD_KEYS.contains(card) && !"TOTAL".equals(card) ? card : null;
        String q = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        List<Row> matching = new ArrayList<>();
        for (Row row : rows) {
            if (selectedCard != null && !inCard(row, selectedCard)) continue;
            if ("ACTION_REQUIRED".equals(category) && !row.needsAction()) continue;
            if (!q.isEmpty() && !matchesSearch(row.item().tender(), q)) continue;
            if (!matchesUrgency(row, urgency)) continue;
            matching.add(row);
        }
        matching.sort(comparator(sortBy, order)); // stable: equal tenders keep the list order

        int size = Math.max(1, pageSize);
        int totalPages = Math.max(1, (matching.size() + size - 1) / size);
        int safePage = Math.min(Math.max(1, page), totalPages);
        int from = Math.min((safePage - 1) * size, matching.size());
        int to = Math.min(from + size, matching.size());
        List<TenderListSnapshot.Item> pageItems = new ArrayList<>(to - from);
        for (Row row : matching.subList(from, to)) {
            pageItems.add(row.item());
        }
        return new Result(counts, actionRequired, matching.size(), safePage, totalPages, pageItems);
    }

    static Row row(TenderListSnapshot.Item item, String role, boolean seesTpcPrice, String todayIST, LocalDate today) {
        Tender t = item.tender();
        TenderPipelineStage stage = TenderPipelineStage.of(t, role, seesTpcPrice ? t.getTpcPurchasePrice() : null);
        boolean open = !stage.isSubmitted() && !stage.isWon() && !stage.isLost() && !"SKIPPED".equals(stage.stageKey());
        String due = t.getDueDate();
        boolean hasDue = due != null && !due.isEmpty();
        LocalDate dueDay = hasDue ? browserDate(due) : null;
        boolean notPast = hasDue && due.compareTo(todayIST) >= 0;
        boolean closingSoon = notPast && dueDay != null && !dueDay.isAfter(today.plusDays(7)) && open;
        boolean closing3Days = notPast && dueDay != null && !dueDay.isAfter(today.plusDays(3)) && open;
        boolean closingToday = hasDue && due.startsWith(todayIST) && open;
        double cost = t.getEstimatedCost() == null ? 0 : t.getEstimatedCost();
        boolean highValue = cost >= HIGH_VALUE;
        boolean needsAction = stage.needsAction() || closing3Days;
        return new Row(item, stage, closingSoon, closing3Days, closingToday, highValue, needsAction);
    }

    static boolean inCard(Row row, String key) {
        TenderPipelineStage s = row.stage();
        boolean active = !s.isWon() && !s.isLost() && !s.isDeclined();
        return switch (key) {
            case "TOTAL" -> true;
            case "STAGE_1_ASSIGNMENT" -> s.stageNumber() == 1 && active;
            case "STAGE_2_TECH_SPEC" -> s.stageNumber() == 2 && active;
            case "STAGE_3_BID_PREP" -> s.stageNumber() == 3 && active;
            case "STAGE_4_EMD" -> s.stageNumber() == 4 && active;
            case "STAGE_5_DUAL_TRACK" -> s.stageNumber() == 5 && active;
            case "STAGE_6_SUBMISSION" -> s.stageNumber() == 6 && active;
            case "BROCHURE_PENDING" -> brochurePending(row.item().tender()) && active;
            case "STAGE_7_EVALUATION" -> ("SUBMITTED".equals(s.stageKey()) || s.isSubmitted()) && !s.isWon() && !s.isLost();
            case "STATUS_WON" -> s.isWon();
            case "STATUS_LOST" -> s.isLost();
            case "STATUS_NOT_PARTICIPATING" -> (s.isDeclined() && !"SKIPPED".equals(s.stageKey())) || "Not Participating".equals(row.item().tender().getStatus());
            case "STATUS_SKIPPED" -> "SKIPPED".equals(s.stageKey());
            default -> false;
        };
    }

    private static boolean brochurePending(Tender t) {
        return t.getBrochureStatus() != null && t.getBrochureStatus().toLowerCase(Locale.ROOT).equals("pending");
    }

    private static boolean matchesSearch(Tender t, String q) {
        return contains(t.getId(), q) || contains(t.getRefNo(), q) || contains(t.getTitle(), q)
                || contains(t.getAuthority(), q) || contains(t.getProductNameAsPerTender(), q)
                || contains(t.getLocation(), q) || contains(t.getPlace(), q) || contains(t.getState(), q)
                || contains(t.getSector(), q) || contains(t.getVerticalName(), q)
                || contains(t.getMisExecutive(), q) || contains(t.getStatus(), q);
    }

    private static boolean contains(String value, String q) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(q);
    }

    private static boolean matchesUrgency(Row row, String urgency) {
        if (urgency == null) return true;
        return switch (urgency) {
            case "action_required" -> row.needsAction();
            case "today" -> row.closingToday();
            case "3days" -> row.closing3Days();
            case "7days" -> row.closingSoon();
            case "high_value" -> row.highValue();
            default -> true;
        };
    }

    private static Comparator<Row> comparator(String sortBy, String order) {
        Comparator<Row> comparator;
        if ("estimated_cost".equals(sortBy)) {
            comparator = (a, b) -> {
                double x = cost(a), y = cost(b);
                return x < y ? -1 : x > y ? 1 : 0;
            };
        } else if ("scraped_at".equals(sortBy)) {
            comparator = Comparator.comparing(text(Tender::getScrapedAt, ""));
        } else {
            comparator = Comparator.comparing(text(Tender::getDueDate, "9999-99-99"));
        }
        return "asc".equals(order) ? comparator : comparator.reversed();
    }

    private static double cost(Row row) {
        Double cost = row.item().tender().getEstimatedCost();
        return cost == null ? 0 : cost;
    }

    private static Function<Row, String> text(Function<Tender, String> field, String whenEmpty) {
        return row -> {
            String value = field.apply(row.item().tender());
            return value == null || value.isEmpty() ? whenEmpty : value;
        };
    }

    /**
     * The day the browser reads from {@code value + "T00:00:00+05:30"}, or null when it reads no date
     * (most stored due dates include a time, which the browser does not read this way).
     */
    static LocalDate browserDate(String value) {
        Matcher m = BROWSER_DATE.matcher(value);
        if (!m.matches()) return null;
        int year = Integer.parseInt(m.group(1));
        int month = m.group(2) == null ? 1 : Integer.parseInt(m.group(2));
        int day = m.group(3) == null ? 1 : Integer.parseInt(m.group(3));
        if (month < 1 || month > 12 || day < 1 || day > 31) return null;
        return LocalDate.of(year, month, 1).plusDays(day - 1L);
    }
}
