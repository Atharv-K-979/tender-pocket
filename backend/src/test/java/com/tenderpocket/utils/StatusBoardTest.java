package com.tenderpocket.utils;

import com.tenderpocket.cache.TenderListSnapshot;
import com.tenderpocket.models.Tender;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The Status page's cards, filters, sort and pages (StatusDashboard.tsx), worked out on the server. */
class StatusBoardTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 10);
    private static final String TODAY_IST = TODAY.toString();

    private static Tender tender(String id) {
        Tender t = new Tender();
        t.setId(id);
        t.setTitle("Tender " + id);
        return t;
    }

    private static List<TenderListSnapshot.Item> items(Tender... tenders) {
        List<TenderListSnapshot.Item> items = new ArrayList<>();
        for (Tender t : tenders) {
            items.add(new TenderListSnapshot.Item(t, 0, 0, t.getStatus()));
        }
        return items;
    }

    private static List<String> ids(StatusBoard.Result result) {
        return result.tenders().stream().map(item -> item.tender().getId()).toList();
    }

    private static StatusBoard.Result board(List<TenderListSnapshot.Item> items, String role, String card, String category,
                                            String query, String urgency, String sortBy, String order, int page, int size) {
        return StatusBoard.build(items, role, true, TODAY_IST, card, category, query, urgency, sortBy, order, page, size);
    }

    /** New (due today), assigned, brochure pending at bid prep, won, and not participating. */
    private static List<TenderListSnapshot.Item> sample() {
        Tender dueToday = tender("A");
        dueToday.setDueDate(TODAY_IST);
        dueToday.setAuthority("Indian Railways");

        Tender assigned = tender("B");
        assigned.setMisExecutive("exec1");
        assigned.setDueDate(TODAY.plusDays(2) + " 18:00:00");

        Tender brochure = tender("C");
        brochure.setMisExecutive("exec1");
        brochure.setSpecVerificationStatus("Approved");
        brochure.setBrochureStatus("Pending");
        brochure.setDueDate(TODAY.plusDays(20) + " 18:00:00");

        Tender won = tender("D");
        won.setStatus("Awarded");
        won.setEstimatedCost(20_000_000.0);

        Tender declined = tender("E");
        declined.setStatus("Not Participating");
        declined.setDueDate(TODAY.plusDays(1).toString());

        return items(dueToday, assigned, brochure, won, declined);
    }

    @Test
    void everyCardIsCountedOverTheWholeList() {
        StatusBoard.Result result = board(sample(), "MIS Team", "", "ALL", "", "", "due_date", "asc", 1, 20);
        assertEquals(5, result.counts().get("TOTAL"));
        assertEquals(1, result.counts().get("STAGE_1_ASSIGNMENT"));
        assertEquals(1, result.counts().get("STAGE_2_TECH_SPEC"));
        assertEquals(1, result.counts().get("STAGE_3_BID_PREP"));
        assertEquals(1, result.counts().get("BROCHURE_PENDING"));
        assertEquals(0, result.counts().get("STAGE_7_EVALUATION"), "a won tender is not under evaluation");
        assertEquals(1, result.counts().get("STATUS_WON"));
        assertEquals(1, result.counts().get("STATUS_NOT_PARTICIPATING"));
        assertEquals(5, result.total());
    }

    @Test
    void aCardShowsOnlyItsTenders() {
        assertEquals(List.of("B"), ids(board(sample(), "MIS Team", "STAGE_2_TECH_SPEC", "ALL", "", "", "due_date", "asc", 1, 20)));
        assertEquals(5, board(sample(), "MIS Team", "TOTAL", "ALL", "", "", "due_date", "asc", 1, 20).total());
        assertEquals(5, board(sample(), "MIS Team", "NOT_A_CARD", "ALL", "", "", "due_date", "asc", 1, 20).total());
    }

    @Test
    void actionRequiredDependsOnTheRoleAndOnClosingWithinThreeDays() {
        // Executive: B (generate specs) and C (bid package); A and E close within 3 days (the page
        // leaves out submitted, won and lost tenders there, not declined ones).
        StatusBoard.Result executive = board(sample(), "Tender Executive", "", "ACTION_REQUIRED", "", "", "due_date", "asc", 1, 20);
        assertEquals(4, executive.actionRequired());
        assertEquals(List.of("A", "E", "B", "C"), ids(executive));
        // MIS Team: A (assign an executive) and E (closing).
        assertEquals(List.of("A", "E"), ids(board(sample(), "MIS Team", "", "", "", "action_required", "due_date", "asc", 1, 20)));
    }

    @Test
    void closingAlertsReadDueDatesAsTheBrowserDid() {
        // B is due in 2 days, but stored with a time: the page's date check never read such dates.
        assertEquals(List.of("A", "E"), ids(board(sample(), "Admin", "", "", "", "3days", "due_date", "asc", 1, 20)));
        assertEquals(List.of("A"), ids(board(sample(), "Admin", "", "", "", "today", "due_date", "asc", 1, 20)));
        assertEquals(List.of("D"), ids(board(sample(), "Admin", "", "", "", "high_value", "due_date", "asc", 1, 20)));
    }

    @Test
    void theSearchBoxLooksAtTheListedFieldsIgnoringCase() {
        assertEquals(List.of("A"), ids(board(sample(), "Admin", "", "", "  RAILWAYS ", "", "due_date", "asc", 1, 20)));
        assertEquals(List.of("B", "C"), ids(board(sample(), "Admin", "", "", "exec1", "", "due_date", "asc", 1, 20)));
    }

    @Test
    void sortingKeepsTheListOrderForEqualTendersAndPutsMissingDueDatesLast() {
        assertEquals(List.of("A", "E", "B", "C", "D"), ids(board(sample(), "Admin", "", "", "", "", "due_date", "asc", 1, 20)));
        assertEquals(List.of("D", "C", "B", "E", "A"), ids(board(sample(), "Admin", "", "", "", "", "due_date", "desc", 1, 20)));
        // Only D has a cost; the others are equal and keep their order.
        assertEquals(List.of("D", "A", "B", "C", "E"), ids(board(sample(), "Admin", "", "", "", "", "estimated_cost", "desc", 1, 20)));
    }

    @Test
    void aPageAfterTheLastShowsTheLastPage() {
        StatusBoard.Result result = board(sample(), "Admin", "", "", "", "", "due_date", "asc", 9, 2);
        assertEquals(3, result.totalPages());
        assertEquals(3, result.page());
        assertEquals(List.of("D"), ids(result));
    }

    @Test
    void browserDatesAreOnlyTheIsoDateForms() {
        assertEquals(LocalDate.of(2026, 12, 10), StatusBoard.browserDate("2026-12-10"));
        assertEquals(LocalDate.of(2026, 3, 2), StatusBoard.browserDate("2026-02-30"), "day 30 of February rolls over");
        assertEquals(LocalDate.of(2027, 1, 1), StatusBoard.browserDate("2027"));
        assertEquals(LocalDate.of(2026, 12, 1), StatusBoard.browserDate("2026-12"));
        assertNull(StatusBoard.browserDate("2026-12-10 18:00:00"));
        assertNull(StatusBoard.browserDate("10 Dec 2026"));
        assertNull(StatusBoard.browserDate("2026-13-01"));
        assertNull(StatusBoard.browserDate("2026-12-00"));
    }
}
