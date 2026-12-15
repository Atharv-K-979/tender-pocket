package com.tenderpocket.utils;

import com.tenderpocket.cache.TenderListSnapshot;
import com.tenderpocket.models.Tender;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Work Summary's numbers, search, sort and groups (page.tsx), worked out on the server. */
class AssignmentSummaryTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 10, 12, 0);
    private static final long NOW_MILLIS = NOW.atZone(IST).toInstant().toEpochMilli();

    private static Tender tender(String id, String executive, String assigner, String assignedAt) {
        Tender t = new Tender();
        t.setId(id);
        t.setTitle("Tender " + id);
        t.setMisExecutive(executive);
        t.setAssignedBy(assigner);
        t.setAssignedAt(assignedAt);
        return t;
    }

    private static List<TenderListSnapshot.Item> items(Tender... tenders) {
        List<TenderListSnapshot.Item> items = new ArrayList<>();
        for (Tender t : tenders) {
            items.add(new TenderListSnapshot.Item(t, 0, 0, t.getStatus()));
        }
        return items;
    }

    private static List<String> ids(List<TenderListSnapshot.Item> items) {
        return items.stream().map(item -> item.tender().getId()).toList();
    }

    @Test
    void onlyTendersWithAnExecutiveAreAssignments() {
        List<TenderListSnapshot.Item> all = items(tender("A", "exec1", "mis1", null), tender("B", null, null, null), tender("C", "", null, null));
        assertEquals(List.of("A"), ids(AssignmentSummary.assigned(all)));
    }

    @Test
    void theNumbersCountAssignersExecutivesAndStaleAssignments() {
        Tender stale = tender("A", "exec1", "mis1", NOW.minusDays(4).toString());
        stale.setStatus("New");
        Tender recent = tender("B", "exec2", "mis2", NOW.minusDays(2).toString());
        recent.setStatus("New");
        Tender oldButStarted = tender("C", "exec2", "mis2", NOW.minusDays(9).toString());
        oldButStarted.setStatus("Participating");
        Tender noAssigner = tender("D", "exec1", null, "not a date");
        noAssigner.setStatus("New");

        AssignmentSummary.Numbers numbers = AssignmentSummary.numbers(items(stale, recent, oldButStarted, noAssigner), NOW_MILLIS);
        assertEquals(4, numbers.totalAssigned());
        assertEquals("mis2", numbers.topAssigner());
        assertEquals(2, numbers.topAssignerCount());
        assertEquals(1, numbers.staleCount());
        assertEquals(2, numbers.activeExecutives());
    }

    @Test
    void theFirstAssignerToReachTheTopCountIsTheTopAssigner() {
        AssignmentSummary.Numbers numbers = AssignmentSummary.numbers(
                items(tender("A", "e", "first", null), tender("B", "e", "second", null)), NOW_MILLIS);
        assertEquals("first", numbers.topAssigner());
        assertEquals("None", AssignmentSummary.numbers(items(), NOW_MILLIS).topAssigner());
    }

    @Test
    void theSearchIgnoresCaseButNotSpaces() {
        List<TenderListSnapshot.Item> assigned = items(tender("A", "Exec1", "mis1", null), tender("B", "exec2", null, null));
        assertEquals(List.of("A"), ids(AssignmentSummary.search(assigned, "EXEC1")));
        assertEquals(List.of("B"), ids(AssignmentSummary.search(assigned, "system")), "no assigner reads as system");
        assertEquals(List.of(), ids(AssignmentSummary.search(assigned, " exec1")));
        assertEquals(List.of("A", "B"), ids(AssignmentSummary.search(assigned, "")));
    }

    @Test
    void theFlatTableSortsByTheChosenColumnKeepingTheListOrderForTies() {
        Tender a = tender("A", "exec2", "mis1", "2026-12-01T10:00:00");
        Tender b = tender("B", "exec1", "mis1", "2026-12-03 10:00:00");
        Tender c = tender("C", "exec1", "mis1", null);
        c.setProductNameAsPerTender("Aardvark scanner");
        List<TenderListSnapshot.Item> list = items(a, b, c);
        assertEquals(List.of("B", "A", "C"), ids(AssignmentSummary.sorted(list, "assigned_at", "desc")));
        assertEquals(List.of("C", "A", "B"), ids(AssignmentSummary.sorted(list, "assigned_at", "asc")));
        assertEquals(List.of("B", "C", "A"), ids(AssignmentSummary.sorted(list, "mis_executive", "asc")));
        assertEquals(List.of("C", "A", "B"), ids(AssignmentSummary.sorted(list, "title", "asc")));
        assertEquals(List.of("A", "B", "C"), ids(AssignmentSummary.sorted(list, "assigned_by", "desc")), "all equal: list order");
    }

    @Test
    void groupsCountEveryTenderButListOnlyTheLimit() {
        List<TenderListSnapshot.Item> list = items(tender("A", "exec1", "mis1", null), tender("B", "exec2", null, null), tender("C", "exec1", "mis1", null));
        List<AssignmentSummary.Group> byExecutive = AssignmentSummary.groups(list, true, 1);
        assertEquals(List.of("exec1", "exec2"), byExecutive.stream().map(AssignmentSummary.Group::name).toList());
        assertEquals(2, byExecutive.get(0).count());
        assertEquals(1, byExecutive.get(0).items().size());
        assertEquals("A", byExecutive.get(0).items().get(0).get("id"));

        List<AssignmentSummary.Group> byAssigner = AssignmentSummary.groups(list, false, 10);
        assertEquals(List.of("mis1", "system"), byAssigner.stream().map(AssignmentSummary.Group::name).toList());
    }

    @Test
    void theRestOfAGroupContinuesWhereItsCardStopped() {
        List<TenderListSnapshot.Item> list = items(tender("A", "exec1", "mis1", null), tender("B", "exec2", null, null),
                tender("C", "exec1", "mis1", null), tender("D", "exec1", null, null), tender("E", "exec1", "mis1", null));
        List<String> all = AssignmentSummary.groups(list, true, 10).get(0).items().stream().map(c -> (String) c.get("id")).toList();
        assertEquals(List.of("A", "C", "D", "E"), all);
        List<String> first = AssignmentSummary.groups(list, true, 1).get(0).items().stream().map(c -> (String) c.get("id")).toList();
        List<String> next = AssignmentSummary.groupItems(list, true, "exec1", 1, 2).stream().map(c -> (String) c.get("id")).toList();
        List<String> last = AssignmentSummary.groupItems(list, true, "exec1", 3, 2).stream().map(c -> (String) c.get("id")).toList();
        assertEquals(List.of("A"), first);
        assertEquals(List.of("C", "D"), next);
        assertEquals(List.of("E"), last);
        assertEquals(List.of(), AssignmentSummary.groupItems(list, true, "exec1", 4, 2));
        assertEquals(List.of("B", "D"), AssignmentSummary.groupItems(list, false, "system", 0, 5).stream().map(c -> (String) c.get("id")).toList());
        assertEquals(List.of(), AssignmentSummary.groupItems(list, true, "nobody", 0, 5));
    }

    @Test
    void storedTimesAreReadAsTheBrowserReadsThem() {
        long indianNoon = LocalDateTime.of(2026, 12, 1, 12, 0).atZone(IST).toInstant().toEpochMilli();
        assertEquals(indianNoon, AssignmentSummary.browserTime("2026-12-01T12:00:00"));
        assertEquals(indianNoon, AssignmentSummary.browserTime("2026-12-01 12:00:00"));
        assertEquals(indianNoon, AssignmentSummary.browserTime("2026-12-01T06:30:00Z"));
        assertNull(AssignmentSummary.browserTime("yesterday"));
    }
}
