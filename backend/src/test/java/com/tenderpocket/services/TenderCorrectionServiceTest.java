package com.tenderpocket.services;

import com.tenderpocket.models.*;
import com.tenderpocket.repositories.*;
import com.tenderpocket.services.TenderCorrectionService.CorrectionException;
import com.tenderpocket.services.TenderProductLines.Line;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** The whole way of a correction, with the tables kept in memory. */
class TenderCorrectionServiceTest {

    private static final String MIS = "MIS Team", EXEC = "Tender Executive", TPC = "TPC Pricing Team", CLEARANCE = "Clearance Team";

    private final TenderCorrectionService service = new TenderCorrectionService();
    private final List<TenderCorrection> corrections = new ArrayList<>();
    private final List<TenderRecheck> rechecks = new ArrayList<>();
    private final List<ActivityLog> logs = new ArrayList<>();
    private final TenderProductService products = mock(TenderProductService.class);
    private final List<TenderApprovalRequest> approvals = new ArrayList<>();
    private final TenderWorkflowState state = new TenderWorkflowState("T1");
    private Tender tender;

    @BeforeEach
    void setUp() {
        tender = CorrectionRulesTest.ready();
        tender.setDueDate(java.time.LocalDate.now().plusDays(10).toString());

        EntityManager em = mock(EntityManager.class);
        when(em.find(eq(Tender.class), any(), any(LockModeType.class))).thenAnswer(i -> tender);
        Query query = mock(Query.class, Mockito.RETURNS_SELF);
        when(em.createNativeQuery(anyString())).thenReturn(query);

        TenderRepository tenders = mock(TenderRepository.class);
        when(tenders.findById(anyString())).thenAnswer(i -> Optional.of(tender));
        when(tenders.findAllById(any())).thenAnswer(i -> List.of(tender));

        TenderCorrectionRepository correctionRepo = mock(TenderCorrectionRepository.class);
        when(correctionRepo.save(any())).thenAnswer(i -> {
            TenderCorrection c = i.getArgument(0);
            if (c.getId() == null) { ReflectionTestUtils.setField(c, "id", corrections.size() + 1L); corrections.add(c); }
            return c;
        });
        when(correctionRepo.findById(any())).thenAnswer(i -> corrections.stream().filter(c -> c.getId().equals(i.getArgument(0))).findFirst());
        when(correctionRepo.findByTenderIdOrderByIdDesc(any())).thenAnswer(i -> { var l = new ArrayList<>(corrections); Collections.reverse(l); return l; });
        when(correctionRepo.findByTenderIdAndStatusIn(any(), any())).thenAnswer(i ->
                corrections.stream().filter(c -> ((Collection<?>) i.getArgument(1)).contains(c.getStatus())).toList());
        when(correctionRepo.findByStatusOrderBySubmittedAtAsc(any())).thenAnswer(i ->
                corrections.stream().filter(c -> c.getStatus().equals(i.getArgument(0))).toList());

        TenderRecheckRepository recheckRepo = mock(TenderRecheckRepository.class);
        when(recheckRepo.save(any())).thenAnswer(i -> {
            TenderRecheck r = i.getArgument(0);
            if (r.getId() == null) { ReflectionTestUtils.setField(r, "id", rechecks.size() + 1L); rechecks.add(r); }
            return r;
        });
        when(recheckRepo.findByTenderIdOrderByIdAsc(any())).thenAnswer(i -> List.copyOf(rechecks));
        when(recheckRepo.findByTenderIdAndStatusOrderByIdAsc(any(), any())).thenAnswer(i ->
                rechecks.stream().filter(r -> r.getStatus().equals(i.getArgument(1))).toList());

        UserRepository users = mock(UserRepository.class);
        when(users.findById("exec2")).thenReturn(Optional.of(new User("exec2", "x", EXEC)));
        ActivityLogRepository logRepo = mock(ActivityLogRepository.class);
        when(logRepo.save(any())).thenAnswer(i -> { logs.add(i.getArgument(0)); return i.getArgument(0); });
        when(products.linesOrDefault(any())).thenAnswer(i -> List.of(new Line("Deep Freezer", tender.getBidQty(), "MDF-1")));

        ReflectionTestUtils.setField(service, "entityManager", em);
        ReflectionTestUtils.setField(service, "tenderRepository", tenders);
        ReflectionTestUtils.setField(service, "correctionRepository", correctionRepo);
        ReflectionTestUtils.setField(service, "recheckRepository", recheckRepo);
        ReflectionTestUtils.setField(service, "corrigendumRepository", mock(TenderCorrigendumRepository.class));
        TenderWorkflowStateRepository states = mock(TenderWorkflowStateRepository.class);
        when(states.findByTenderId(any())).thenReturn(Optional.of(state));
        ReflectionTestUtils.setField(service, "workflowStateRepository", states);
        TenderApprovalRepository approvalRepo = mock(TenderApprovalRepository.class);
        when(approvalRepo.save(any())).thenAnswer(i -> { approvals.add(i.getArgument(0)); return i.getArgument(0); });
        doAnswer(i -> approvals.remove(i.<TenderApprovalRequest>getArgument(0))).when(approvalRepo).delete(any());
        when(approvalRepo.findByTenderIdAndStageOrderByCreatedAtDesc(any(), any())).thenAnswer(i ->
                approvals.stream().filter(a -> a.getStage() == i.getArgument(1)).toList());
        ReflectionTestUtils.setField(service, "approvalRepository", approvalRepo);
        ReflectionTestUtils.setField(service, "productService", products);
        ReflectionTestUtils.setField(service, "userRepository", users);
        ReflectionTestUtils.setField(service, "activityLogRepository", logRepo);
        ReflectionTestUtils.setField(service, "statusHistoryRepository", mock(StatusHistoryRepository.class));
    }

    private static Map<String, Object> assignment(int quantity) {
        Map<String, Object> product = new HashMap<>(Map.of("name", "Deep Freezer", "quantity", quantity));
        return new HashMap<>(Map.of("misExecutive", "exec1", "products", List.of(product)));
    }

    private static int refused(org.junit.jupiter.api.function.Executable action) {
        return assertThrows(CorrectionException.class, action).getStatus();
    }

    private Map<String, Object> step(String role, String user, String name) {
        for (Object s : (List<?>) service.view("T1", role, user).get("steps")) {
            @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) s;
            if (name.equals(m.get("step"))) return m;
        }
        return null;
    }

    @Test
    void aQuantityCorrectionLocksTheSubmissionUntilEveryAmberStepIsAnswered() {
        Long id = service.reopen("T1", "ASSIGNMENT", "Quantity is wrong", MIS, "mis1").getId();
        assertEquals("ASSIGNMENT:CORRECTING", tender.getCorrectionSteps());
        assertNotNull(service.submissionLock("T1"));
        assertEquals(300, tender.getBidQty());

        service.submit("T1", id, assignment(350), MIS, "mis1");
        assertEquals(350, tender.getBidQty());
        assertEquals("Quantity changed from 300 to 350", corrections.get(0).getChanges());
        assertEquals("BID_DOCS:RECHECK,PRICING:RECHECK,DOC_CHECK:RECHECK", tender.getCorrectionSteps());
        assertEquals("SUBMISSION_READY", tender.getCurrentStage());
        assertEquals("Approved", tender.getPricingStatus());

        service.confirmStillCorrect("T1", "BID_DOCS", List.of(1L), EXEC, "exec1");
        service.confirmStillCorrect("T1", "PRICING", List.of(2L), MIS, "mis1");
        assertNotNull(service.submissionLock("T1"));
        service.confirmStillCorrect("T1", "DOC_CHECK", List.of(3L), MIS, "mis1");
        assertNull(service.submissionLock("T1"));
        assertNull(tender.getCorrectionSteps());
    }

    private void correctAssignment(int quantity) {
        Long id = service.reopen("T1", "ASSIGNMENT", "Quantity is wrong", MIS, "mis1").getId();
        service.submit("T1", id, assignment(quantity), MIS, "mis1");
    }

    private void onlyTheSpecificationIsStarted(String status) {
        tender.setSpecVerificationStatus(status);
        tender.setCurrentStage("SPEC_CLEARANCE");
        tender.setWorkingPath(null);
        tender.setPaymentStatus(null);
        tender.setPricingStatus(null);
        tender.setTpcPurchasePrice(null);
        tender.setMisFinalPrice(null);
        tender.setVerificationStatus(null);
        approvals.add(new TenderApprovalRequest("T1", TenderWorkflowStage.SPEC_CLEARANCE, "exec1", "spec1", "PENDING"));
    }

    @Test
    void aSpecificationNotClearedYetIsGeneratedAgainWhenTheQuantityChanges() {
        for (String status : List.of("Pending", "Generated")) {
            approvals.clear();
            onlyTheSpecificationIsStarted(status);
            tender.setBidQty(300);
            correctAssignment(350);
            assertNull(tender.getSpecVerificationStatus(), status);
            assertEquals("SPEC_CLEARANCE", tender.getCurrentStage());
            assertTrue(approvals.isEmpty(), "Clearance is not asked about the old one any more");
            assertNull(tender.getCorrectionSteps());
            assertTrue(corrections.get(corrections.size() - 1).getChanges().endsWith("The technical specification has to be generated again"));
        }
    }

    @Test
    void aSpecificationWithClearanceStaysWhenOnlyTheExecutiveChanges() {
        onlyTheSpecificationIsStarted("Pending");
        Long id = service.reopen("T1", "ASSIGNMENT", "x", MIS, "mis1").getId();
        Map<String, Object> body = assignment(300);
        body.put("misExecutive", "exec2");
        service.submit("T1", id, body, MIS, "mis1");
        assertEquals("Pending", tender.getSpecVerificationStatus());
        assertEquals(1, approvals.size());
    }

    @Test
    void aTpcPriceWithoutFinalPriceIsAskedForAgainWhenTheQuantityChanges() {
        tender.setPricingStatus(null);
        tender.setMisFinalPrice(null);
        tender.setPricingRoute("TPC");
        tender.setCurrentStage("MIS_PRICING");
        approvals.add(new TenderApprovalRequest("T1", TenderWorkflowStage.MIS_PRICING, "tpc1", "mis1", "PENDING"));
        correctAssignment(350);
        assertNull(tender.getTpcPurchasePrice());
        assertEquals("TPC_PRICING", tender.getCurrentStage());
        assertEquals("TPC_PENDING", state.getTrackAPricingStatus());
        assertEquals(List.of(TenderWorkflowStage.TPC_PRICING), approvals.stream().map(TenderApprovalRequest::getStage).toList());
        assertEquals("BID_DOCS:RECHECK,DOC_CHECK:RECHECK", tender.getCorrectionSteps());
        assertFalse(corrections.get(0).getChanges().contains("900"), "the price itself is confidential");
    }

    @Test
    void aFinishedPriceIsCheckedAgainAndNotRemoved() {
        tender.setPricingRoute("TPC");
        correctAssignment(350);
        assertEquals(900.0, tender.getTpcPurchasePrice());
        assertEquals(1000.0, tender.getMisFinalPrice());
        assertTrue(approvals.isEmpty());
    }

    @Test
    void anUnchangedFormIsRefusedAndACorrectionCanBeCancelled() {
        Long id = service.reopen("T1", "ASSIGNMENT", "x", MIS, "mis1").getId();
        assertEquals(400, refused(() -> service.submit("T1", id, assignment(300), MIS, "mis1")));
        service.cancel("T1", id, MIS, "mis1");
        assertNull(service.submissionLock("T1"));
        assertEquals(409, refused(() -> service.submit("T1", id, assignment(350), MIS, "mis1")));
    }

    @Test
    void adminReopensTheAssignmentAndChangesTheExecutive() {
        Long id = service.reopen("T1", "ASSIGNMENT", "Wrong executive", "Admin", "admin").getId();
        @SuppressWarnings("unchecked")
        Map<String, Object> open = (Map<String, Object>) step("Admin", "admin", "ASSIGNMENT").get("correction");
        assertEquals(true, open.get("canCorrect"));
        assertEquals("exec1", ((Map<?, ?>) open.get("values")).get("misExecutive"));

        Map<String, Object> body = assignment(300);
        body.put("misExecutive", "exec2");
        service.submit("T1", id, body, "Admin", "admin");
        assertEquals("exec2", tender.getMisExecutive());
        assertEquals("admin", tender.getAssignedBy());
        assertEquals("Executive changed from exec1 to exec2", corrections.get(0).getChanges());
        assertNull(service.submissionLock("T1"), "changing only the executive asks for no re-check");
        assertEquals(403, refused(() -> service.view("T1", EXEC, "exec1")));
        assertEquals(false, step(EXEC, "exec2", "ASSIGNMENT").get("canReopen"));

        Long emd = service.reopen("T1", "EMD", "x", "Admin", "admin").getId();
        assertEquals(403, refused(() -> service.submit("T1", emd, Map.of("emdApplicable", "false"), "Admin", "admin")));
    }

    @Test
    void reopeningNeedsAReasonAndHappensOncePerStep() {
        assertEquals(400, refused(() -> service.reopen("T1", "EMD", "  ", MIS, "mis1")));
        assertEquals(403, refused(() -> service.reopen("T1", "ASSIGNMENT", "x", EXEC, "exec1")));
        service.reopen("T1", "EMD", "x", MIS, "mis1");
        assertEquals(409, refused(() -> service.reopen("T1", "EMD", "x", MIS, "mis1")));
        service.reopen("T1", "PRICING", "x", MIS, "mis1");
        assertEquals("EMD:CORRECTING,PRICING:CORRECTING", tender.getCorrectionSteps());
    }

    @Test
    void emdReachesTheTenderOnlyAfterMisApproved() {
        Long id = service.reopen("T1", "EMD", "Wrong amount", EXEC, "exec1").getId();
        Map<String, Object> body = Map.of("emdApplicable", true, "emdAmountActual", "7000", "emdPaymentMode", "DD");
        assertEquals(403, refused(() -> service.submit("T1", id, body, MIS, "mis1")));
        service.submit("T1", id, body, EXEC, "exec1");
        assertEquals(5000.0, tender.getEmdAmountActual());
        assertEquals("EMD:CHECKING", tender.getCorrectionSteps());

        assertEquals(400, refused(() -> service.review("T1", id, false, "", Map.of(), MIS, "mis1")));
        service.review("T1", id, false, "Still wrong", Map.of(), MIS, "mis1");
        assertNotNull(service.submissionLock("T1"));
        assertEquals("EMD:CORRECTING", tender.getCorrectionSteps());

        service.submit("T1", id, Map.of("emdApplicable", true, "emdAmountActual", "7500", "emdPaymentMode", "DD"), EXEC, "exec1");
        service.review("T1", id, true, "", Map.of(), MIS, "mis1");
        assertEquals(7500.0, tender.getEmdAmountActual());
        assertNull(service.submissionLock("T1"));
        assertTrue(rechecks.isEmpty());
    }

    @Test
    void aSpecificationNeedsANewVersionAndTheClearanceTeam() {
        Long id = service.reopen("T1", "TECH_SPEC", "Wrong model", EXEC, "exec1").getId();
        assertEquals(409, refused(() -> service.submit("T1", id, Map.of(), EXEC, "exec1")));
        assertTrue(service.recordNewVersion("T1", CorrectionStep.TECH_SPEC, 2));
        assertEquals(409, refused(() -> service.cancel("T1", id, EXEC, "exec1")));
        service.submit("T1", id, Map.of(), EXEC, "exec1");
        assertFalse(service.recordNewVersion("T1", CorrectionStep.TECH_SPEC, 3), "it is with the checker now");
        assertEquals(1, service.waitingForCheck(CLEARANCE, "c1").size());
        assertEquals(0, service.waitingForCheck(MIS, "mis1").size());
        service.review("T1", id, true, "", Map.of("complianceType", "COMPLY WITH DEVIATIONS"), CLEARANCE, "c1");
        assertEquals("COMPLY WITH DEVIATIONS", tender.getSpecComplianceType());
        assertEquals("BID_DOCS:RECHECK,PRICING:RECHECK,DOC_CHECK:RECHECK", tender.getCorrectionSteps());
    }

    @Test
    void correctingAnAmberStepAnswersIt() {
        Long id = service.reopen("T1", "TECH_SPEC", "x", EXEC, "exec1").getId();
        service.recordNewVersion("T1", CorrectionStep.TECH_SPEC, 2);
        service.submit("T1", id, Map.of(), EXEC, "exec1");
        service.review("T1", id, true, "", Map.of(), CLEARANCE, "c1");

        Long bid = service.reopen("T1", "BID_DOCS", "New specification", EXEC, "exec1").getId();
        assertEquals(409, refused(() -> service.confirmStillCorrect("T1", "BID_DOCS", List.of(1L), EXEC, "exec1")));
        service.recordNewVersion("T1", CorrectionStep.BID_DOCS, 2);
        service.submit("T1", bid, Map.of(), EXEC, "exec1");
        assertEquals("UPDATED", rechecks.get(0).getStatus());
        assertFalse(tender.getCorrectionSteps().contains("BID_DOCS"));
    }

    @Test
    void pricesAreHiddenFromTheExecutive() {
        Long id = service.reopen("T1", "PRICING", "Was 900 rupees", TPC, "tpc1").getId();
        service.submit("T1", id, Map.of("tpcPurchasePrice", "850", "misFinalPrice", "1"), TPC, "tpc1");
        assertEquals(900.0, tender.getTpcPurchasePrice());
        assertEquals("PRICING:CHECKING", tender.getCorrectionSteps());
        service.review("T1", id, true, "850 is fine", Map.of("misFinalPrice", "980"), MIS, "mis1");
        assertEquals(850.0, tender.getTpcPurchasePrice());
        assertEquals(980.0, tender.getMisFinalPrice());

        // The view also holds times such as 2026-12-25T10:49:09.900123Z. They are taken out first: the digits
        // of a time are not a price, and about 1 run in 15 had "850", "900" or "980" in one of them.
        String seen = service.view("T1", EXEC, "exec1").toString()
                .replaceAll("\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z?", "<time>");
        assertTrue(seen.contains("Price was corrected"));
        assertTrue(seen.contains("<time>"), "the view is expected to hold times");
        for (String secret : List.of("850", "900", "980")) {
            assertFalse(seen.contains(secret), secret);
            logs.forEach(l -> assertFalse(l.getDetails().contains(secret), l.getDetails()));
        }
        assertTrue(service.view("T1", MIS, "mis1").toString().contains("850"));
    }

    @Test
    void afterFilingMisConfirmsTheFilingLast() {
        tender.setStatus("Submitted");
        tender.setSubmissionStatus("Approved");
        tender.setCurrentStage("WIN_LOSS_PENDING");
        Long id = service.reopen("T1", "PRICING", "x", MIS, "mis1").getId();
        service.submit("T1", id, Map.of("misFinalPrice", "990"), MIS, "mis1");
        assertEquals("SUBMISSION:RECHECK", tender.getCorrectionSteps());
        Long emd = service.reopen("T1", "EMD", "x", MIS, "mis1").getId();
        assertEquals(409, refused(() -> service.confirmStillCorrect("T1", "SUBMISSION", List.of(1L), MIS, "mis1")));
        service.cancel("T1", emd, MIS, "mis1");
        service.confirmStillCorrect("T1", "SUBMISSION", List.of(1L), MIS, "mis1");
        assertNull(tender.getCorrectionSteps());
        assertEquals("WIN_LOSS_PENDING", tender.getCurrentStage());
    }

    @Test
    void whatEachLoginSees() {
        assertEquals(true, step(MIS, "mis1", "ASSIGNMENT").get("canReopen"));
        assertEquals(false, step(EXEC, "exec1", "ASSIGNMENT").get("canReopen"));
        assertEquals(403, refused(() -> service.view("T1", EXEC, "exec2")));
        assertNull(step(CLEARANCE, "c1", "EMD"));
        assertNull(step("Brochure Team", "b1", "TECH_SPEC"));
    }

    @Test
    void aSkippedTenderIsFrozen() {
        Long id = service.reopen("T1", "EMD", "x", MIS, "mis1").getId();
        tender.setStatus("Skipped");
        tender.setCurrentStage("SKIPPED");
        assertEquals(409, refused(() -> service.cancel("T1", id, MIS, "mis1")));
    }
}
