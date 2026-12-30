package com.tenderpocket.controllers;

import com.tenderpocket.cache.TenderListSnapshot;
import com.tenderpocket.models.Tender;
import com.tenderpocket.repositories.TenderRepository;
import com.tenderpocket.repositories.TenderRepository.TenderAnalyticsProjection;
import com.tenderpocket.services.TenderStatusResolver;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class AnalyticsControllerTest {

    @Mock
    private TenderRepository tenderRepository;

    @Mock
    private EntityManager entityManager;

    @Mock
    private Query nativeQuery;

    @Mock
    private TenderListSnapshot tenderListSnapshot;

    @InjectMocks
    private AnalyticsController analyticsController;

    private static class MockProjection implements TenderAnalyticsProjection {
        private String id;
        private String status;
        private Double estimatedCost;
        private String dueDate;
        private String scrapedAt;
        private String publishDate;
        private String assignedAt;
        private String entryDate;
        private String misExecutive;
        private String currentStage;
        private Double tpcPurchasePrice;
        private String specVerificationStatus;
        private String assignedMisMemberSpec;
        private String pricingRoute;

        MockProjection(String id, String status, Double cost, String dueDate, String scrapedAt,
                       String publishDate, String assignedAt, String entryDate, String misExecutive,
                       String currentStage, Double tpcPrice, String specStatus, String assignedSpec) {
            this.id = id;
            this.status = status;
            this.estimatedCost = cost;
            this.dueDate = dueDate;
            this.scrapedAt = scrapedAt;
            this.publishDate = publishDate;
            this.assignedAt = assignedAt;
            this.entryDate = entryDate;
            this.misExecutive = misExecutive;
            this.currentStage = currentStage;
            this.tpcPurchasePrice = tpcPrice;
            this.specVerificationStatus = specStatus;
            this.assignedMisMemberSpec = assignedSpec;
        }

        @Override public String getId() { return id; }
        @Override public String getStatus() { return status; }
        @Override public Double getEstimatedCost() { return estimatedCost; }
        @Override public String getDueDate() { return dueDate; }
        @Override public String getScrapedAt() { return scrapedAt; }
        @Override public String getPublishDate() { return publishDate; }
        @Override public String getAssignedAt() { return assignedAt; }
        @Override public String getEntryDate() { return entryDate; }
        @Override public String getMisExecutive() { return misExecutive; }
        @Override public String getCurrentStage() { return currentStage; }
        @Override public Double getTpcPurchasePrice() { return tpcPurchasePrice; }
        @Override public Double getMisFinalPrice() { return null; }
        @Override public String getSpecVerificationStatus() { return specVerificationStatus; }
        @Override public String getAssignedMisMemberSpec() { return assignedMisMemberSpec; }
        @Override public String getPricingRoute() { return pricingRoute; }
    }

    private MockProjection proj1;
    private MockProjection proj2;
    private MockProjection proj3;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        SecurityContextHolder.clearContext();

        proj1 = new MockProjection("T1", "Participating", 1500000.0, "2026-11-01 10:00:00",
                "2026-10-15 10:00:00", "2026-10-14", "2026-10-16", "2026-10-15",
                "exec1", "SPEC_CLEARANCE", 1200000.0, "Approved", "clearance");

        proj2 = new MockProjection("T2", "Submitted", 3500000.0, "2026-11-15 10:00:00",
                "2026-10-18 10:00:00", "2026-10-17", "2026-10-19", "2026-10-18",
                "exec2", "TPC_PRICING", 0.0, "Pending", "spec_member");

        proj3 = new MockProjection("T3", "Issued", 5000000.0, "2026-11-20 10:00:00",
                java.time.LocalDate.now().toString() + " 10:00:00", java.time.LocalDate.now().toString(), null, java.time.LocalDate.now().toString(),
                null, "NEW", null, "None", null);

        when(entityManager.createNativeQuery(anyString())).thenReturn(nativeQuery);
        when(nativeQuery.getResultList()).thenReturn(Collections.emptyList());
    }

    private void authenticate(String username, String role) {
        SimpleGrantedAuthority authority = new SimpleGrantedAuthority("ROLE_" + role.toUpperCase().replace(" ", "_"));
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                username, null, Collections.singletonList(authority));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    // ── Dashboard numbers: counted from the tender list kept in memory ─────────────────

    private static final java.time.ZoneId IST = java.time.ZoneId.of("Asia/Kolkata");

    private static String day(int daysFromToday) {
        return java.time.LocalDate.now(IST).plusDays(daysFromToday).toString();
    }

    private static Tender tender(String id, String storedStatus, String dueDate, String misExecutive) {
        Tender t = new Tender();
        t.setId(id);
        t.setStatus(storedStatus);
        t.setDueDate(dueDate);
        t.setMisExecutive(misExecutive);
        t.setScrapedAt(day(0) + " 10:00:00");
        t.setEstimatedCost(100_000.0);
        return t;
    }

    /** An item as the tender list builds it: a copy with the status resolved for today, plus the stored status. */
    private static TenderListSnapshot.Item item(Tender row) {
        Tender copy = TenderListSnapshot.summaryCopy(row);
        copy.setStatus(TenderStatusResolver.resolve(row, day(0)));
        return new TenderListSnapshot.Item(copy, 0L, 0L, row.getStatus());
    }

    private void listHolds(Tender... rows) {
        List<TenderListSnapshot.Item> items = new ArrayList<>();
        for (Tender row : rows) items.add(item(row));
        when(tenderListSnapshot.items(anyString())).thenReturn(items);
    }

    private Map<?, ?> metricsFor(String username, String role) {
        authenticate(username, role);
        ResponseEntity<?> response = analyticsController.getAnalytics(role, username);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        Map<?, ?> body = (Map<?, ?>) response.getBody();
        assertNotNull(body);
        assertTrue((Boolean) body.get("success"));
        return (Map<?, ?>) body.get("metrics");
    }

    @Test
    void adminNumbersAreCountedFromTheListInMemory() {
        listHolds(tender("T1", "Participating", day(10) + " 10:00:00", "exec1"),
                tender("T2", "Filed", day(10) + " 10:00:00", "exec2"),
                tender("T3", "Issued", day(10) + " 10:00:00", null),
                tender("T4", "Participating", day(-3) + " 10:00:00", "exec1"));

        Map<?, ?> metrics = metricsFor("admin", "Admin");
        assertEquals(4, metrics.get("totalTenders"));
        assertEquals(1, metrics.get("participatingCount"));
        assertEquals(1, metrics.get("filedCount"));
        assertEquals(1, metrics.get("issuedCount"));
        assertEquals(1, metrics.get("nonSubmissionLossCount")); // past its due date: Missed Deadline

        verify(tenderListSnapshot).items(day(0));
        verify(tenderRepository, never()).findAllForAnalytics();
        verify(tenderRepository, never()).findForAnalyticsByExecutive(anyString());
    }

    @Test
    void rolesThatSeeEveryTenderShareOneComputation() {
        listHolds(tender("T1", "Participating", day(10) + " 10:00:00", "exec1"));

        Map<?, ?> admin = metricsFor("admin", "Admin");
        Map<?, ?> mis = metricsFor("misteam", "MIS Team");
        Map<?, ?> tpc = metricsFor("tpc", "TPC Pricing Team");
        assertEquals(admin, mis);
        assertEquals(admin, tpc);
        verify(tenderListSnapshot, times(1)).items(anyString());

        // The Brochure Team has two extra counts, so it gets its own result.
        Map<?, ?> brochure = metricsFor("brochure", "Brochure Team");
        assertTrue(brochure.containsKey("brochurePendingCount"));
        assertFalse(admin.containsKey("brochurePendingCount"));
        verify(tenderListSnapshot, times(2)).items(anyString());
    }

    @Test
    void theCountsFollowATenderChangeAtOnce() {
        listHolds(tender("T1", "New", day(10) + " 10:00:00", "exec1"));
        assertEquals(1, metricsFor("admin", "Admin").get("issuedCount"));
        assertEquals(1, metricsFor("admin", "Admin").get("issuedCount"));
        verify(tenderListSnapshot, times(1)).items(anyString()); // nothing changed: counted once

        // A user accepts the bid: the very next request shows it, without waiting for the five minutes.
        listHolds(tender("T1", "Participating", day(10) + " 10:00:00", "exec1"));
        com.tenderpocket.cache.DataVersion.tenderChanged("T1");
        Map<?, ?> after = metricsFor("misteam", "MIS Team");
        assertEquals(0, after.get("issuedCount"));
        assertEquals(1, after.get("participatingCount"));
    }

    @Test
    void anExecutiveCountsOnlyTheirOwnTenders() {
        listHolds(tender("T1", "Participating", day(10) + " 10:00:00", "exec1"),
                tender("T2", "Participating", day(10) + " 10:00:00", "exec2"),
                tender("T3", "Participating", day(10) + " 10:00:00", "EXEC1"),
                tender("T4", "Issued", day(10) + " 10:00:00", null));

        Map<?, ?> exec1 = metricsFor("exec1", "Tender Executive");
        assertEquals(1, exec1.get("totalTenders"));
        assertEquals(1, exec1.get("participatingCount"));

        Map<?, ?> exec2 = metricsFor("exec2", "Tender Executive");
        assertEquals(1, exec2.get("totalTenders"));
        verify(tenderRepository, never()).findForAnalyticsByExecutive(anyString());
    }

    @Test
    void tendersWithACorrigendumAreCountedWhateverTheirStatus() {
        Tender open = tender("T1", "Participating", day(10) + " 10:00:00", "exec1");
        open.setCorrigendumRemark("Yes");
        Tender unassigned = tender("T2", "Issued", day(10) + " 10:00:00", null);
        unassigned.setCorrigendumRemark("Yes");
        Tender without = tender("T3", "Issued", day(10) + " 10:00:00", "exec1");
        without.setCorrigendumRemark("No");
        listHolds(open, unassigned, without, tender("T4", "Issued", day(10) + " 10:00:00", null));

        assertEquals(2, metricsFor("admin1", "Admin").get("corrigendumCount"));
        assertEquals(1, metricsFor("exec1", "Tender Executive").get("corrigendumCount"));
    }

    @Test
    void theClearanceViewSelectsTheSameTendersAsItsQueryDid() {
        Tender ownName = tender("T1", "Participating", day(10) + " 10:00:00", "exec1");
        ownName.setAssignedMisMemberSpec("Clearance1");
        ownName.setSpecVerificationStatus("Approved");
        Tender team = tender("T2", "Participating", day(10) + " 10:00:00", "exec1");
        team.setAssignedMisMemberSpec("Clearance Team");
        Tender teamShort = tender("T3", "Participating", day(10) + " 10:00:00", "exec1");
        teamShort.setAssignedMisMemberSpec("CLEARANCE");
        Tender inStage = tender("T4", "Participating", day(10) + " 10:00:00", "exec1");
        inStage.setCurrentStage("spec_clearance");
        Tender someoneElse = tender("T5", "Participating", day(10) + " 10:00:00", "exec1");
        someoneElse.setAssignedMisMemberSpec("clearance2");
        Tender notInClearance = tender("T6", "Participating", day(10) + " 10:00:00", "exec1");
        notInClearance.setCurrentStage("TPC_PRICING");
        listHolds(ownName, team, teamShort, inStage, someoneElse, notInClearance);

        Map<?, ?> metrics = metricsFor("clearance1", "Clearance Team");
        assertEquals(4, metrics.get("totalTenders"));
        assertEquals(1, metrics.get("specApprovedCount"));
        verify(tenderRepository, never()).findForAnalyticsBySpecMember(anyString());
    }

    @Test
    void aTenderRejectedByTpcIsCountedFromItsStoredStatus() {
        Tender rejected = tender("T1", "Rejected", day(-5) + " 10:00:00", "exec1");
        Tender pending = tender("T2", "Participating", day(10) + " 10:00:00", "exec1");
        pending.setCurrentStage("TPC_PRICING");
        listHolds(rejected, pending);

        Map<?, ?> metrics = metricsFor("tpc", "TPC Pricing Team");
        assertEquals(1, metrics.get("tpcRejectedCount"));
        assertEquals(1, metrics.get("tpcPendingCount"));
    }

    @Test
    void testExecutivePerformanceCalculations() {
        authenticate("exec1", "Tender Executive");
        when(tenderRepository.findForAnalyticsByExecutive("exec1")).thenReturn(List.of(proj1));

        ResponseEntity<?> response = analyticsController.getExecutivePerformance("exec1", "Tender Executive");
        assertEquals(HttpStatus.OK, response.getStatusCode());

        Map<?, ?> body = (Map<?, ?>) response.getBody();
        assertNotNull(body);
        assertTrue((Boolean) body.get("success"));
        assertEquals("exec1", body.get("username"));

        Map<?, ?> dist = (Map<?, ?>) body.get("statusDistribution");
        assertEquals(1, dist.get("Participating"));

        verify(tenderRepository, times(1)).findForAnalyticsByExecutive("exec1");
    }

    @Test
    void testTenderStatusResolverWithProjection() {
        String todayIST = "2026-10-22";

        // Active participating
        assertEquals("Participating", TenderStatusResolver.resolve(proj1, todayIST));

        // Submitted
        assertEquals("Submitted", TenderStatusResolver.resolve(proj2, todayIST));

        // Overdue deadline
        MockProjection overdue = new MockProjection("T4", "Participating", 100.0, "2026-10-01 10:00:00",
                "2026-09-01 10:00:00", "2026-09-01", "2026-09-02", "2026-09-02",
                "exec1", "SPEC_CLEARANCE", null, "None", null);
        assertEquals("Missed Deadline", TenderStatusResolver.resolve(overdue, todayIST));
    }
}
