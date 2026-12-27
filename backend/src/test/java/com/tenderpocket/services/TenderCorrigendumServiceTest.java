package com.tenderpocket.services;

import com.tenderpocket.models.*;
import com.tenderpocket.repositories.*;
import com.tenderpocket.services.GemCorrigendumPage.Entry;
import com.tenderpocket.services.TenderCorrectionService.CorrectionException;
import com.tenderpocket.services.TenderCorrigendumService.Download;
import com.tenderpocket.services.TenderProductLines.Line;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** A corrigendum from its arrival to the last step checked again, with the tables kept in memory. */
class TenderCorrigendumServiceTest {

    private static final String MIS = "MIS Team", EXEC = "Tender Executive", TPC = "TPC Pricing Team", CLEARANCE = "Clearance Team";
    private static final byte[] PDF = "%PDF-1.4 new terms".getBytes();
    private static final String OLD_END = day(5) + " 18:00:00", NEW_END = day(12) + " 18:00:00";

    private final TenderCorrigendumService service = new TenderCorrigendumService();
    private final TenderCorrectionService correctionService = new TenderCorrectionService();
    private final List<TenderCorrigendum> corrigenda = new ArrayList<>();
    private final List<TenderCorrigendumRequest> requests = new ArrayList<>();
    private final List<TenderCorrection> corrections = new ArrayList<>();
    private final List<TenderRecheck> rechecks = new ArrayList<>();
    private final List<ActivityLog> logs = new ArrayList<>();
    private final Map<String, byte[]> files = new HashMap<>();
    private Tender tender;

    private static String day(int plus) { return LocalDate.now().plusDays(plus).toString(); }

    @BeforeEach
    void setUp() {
        tender = CorrectionRulesTest.ready();
        tender.setDueDate(OLD_END);

        EntityManager em = mock(EntityManager.class);
        when(em.find(eq(Tender.class), any(), any(LockModeType.class))).thenAnswer(i -> tender);
        Query query = mock(Query.class, Mockito.RETURNS_SELF);
        when(em.createNativeQuery(anyString())).thenReturn(query);

        TenderRepository tenders = mock(TenderRepository.class);
        when(tenders.findById(anyString())).thenAnswer(i -> Optional.of(tender));
        when(tenders.findAllById(any())).thenAnswer(i -> List.of(tender));

        TenderCorrigendumRepository corrigendumRepo = mock(TenderCorrigendumRepository.class);
        when(corrigendumRepo.save(any())).thenAnswer(i -> {
            TenderCorrigendum c = i.getArgument(0);
            if (c.getId() == null) { c.setId(corrigenda.size() + 1L); corrigenda.add(c); }
            return c;
        });
        when(corrigendumRepo.findByTenderIdOrderByPublishedAtDescIdDesc(any())).thenAnswer(i -> corrigenda.stream()
                .sorted(Comparator.comparing(TenderCorrigendum::getPublishedAt).thenComparing(TenderCorrigendum::getId).reversed()).toList());
        when(corrigendumRepo.existsByTenderIdAndStatus(any(), any())).thenAnswer(i -> corrigenda.stream().anyMatch(c -> c.getStatus().equals(i.getArgument(1))));
        when(corrigendumRepo.findWaitingOfAssignedTenders()).thenAnswer(i -> corrigenda.stream().filter(TenderCorrigendum::isWaiting).toList());

        TenderCorrigendumRequestRepository requestRepo = mock(TenderCorrigendumRequestRepository.class);
        when(requestRepo.save(any())).thenAnswer(i -> {
            TenderCorrigendumRequest r = i.getArgument(0);
            if (r.getId() == null) { r.setId(requests.size() + 1L); requests.add(r); }
            return r;
        });
        when(requestRepo.findByTenderIdOrderByIdDesc(any())).thenAnswer(i -> { var l = new ArrayList<>(requests); Collections.reverse(l); return l; });
        when(requestRepo.findByStatusOrderByIdDesc(any())).thenAnswer(i -> requests.stream().filter(r -> r.getStatus().equals(i.getArgument(0))).toList());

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

        TenderRecheckRepository recheckRepo = mock(TenderRecheckRepository.class);
        when(recheckRepo.save(any())).thenAnswer(i -> {
            TenderRecheck r = i.getArgument(0);
            if (r.getId() == null) { r.setId(rechecks.size() + 1L); rechecks.add(r); }
            return r;
        });
        when(recheckRepo.findByTenderIdOrderByIdAsc(any())).thenAnswer(i -> List.copyOf(rechecks));
        when(recheckRepo.findByTenderIdAndStatusOrderByIdAsc(any(), any())).thenAnswer(i ->
                rechecks.stream().filter(r -> r.getStatus().equals(i.getArgument(1))).toList());

        ActivityLogRepository logRepo = mock(ActivityLogRepository.class);
        when(logRepo.save(any())).thenAnswer(i -> { logs.add(i.getArgument(0)); return i.getArgument(0); });
        ObjectStorageService storage = mock(ObjectStorageService.class);
        when(storage.upload(anyString(), any(byte[].class), anyString())).thenAnswer(i -> { files.put(i.getArgument(0), i.getArgument(1)); return i.getArgument(0); });
        TenderProductService products = mock(TenderProductService.class);
        when(products.linesOrDefault(any())).thenAnswer(i -> List.of(new Line("Deep Freezer", tender.getBidQty(), "MDF-1")));

        set(correctionService, "entityManager", em, "tenderRepository", tenders, "correctionRepository", correctionRepo,
                "recheckRepository", recheckRepo, "corrigendumRepository", corrigendumRepo,
                "workflowStateRepository", mock(TenderWorkflowStateRepository.class), "productService", products,
                "userRepository", mock(UserRepository.class), "activityLogRepository", logRepo,
                "statusHistoryRepository", mock(StatusHistoryRepository.class));
        set(service, "entityManager", em, "tenderRepository", tenders, "corrigendumRepository", corrigendumRepo,
                "requestRepository", requestRepo, "checkRepository", mock(TenderCorrigendumCheckRepository.class),
                "correctionService", correctionService, "activityLogRepository", logRepo, "storageService", storage);
    }

    private static void set(Object target, Object... fields) {
        for (int i = 0; i < fields.length; i += 2) ReflectionTestUtils.setField(target, (String) fields[i], fields[i + 1]);
    }

    private static Entry extension(String id, String at, String end) { return new Entry(id, at, end, null, false, null, null); }

    private static Entry document(String id, String at) {
        return new Entry(id, at, null, null, false, "/bidding/bid/showcorrigendumpdf/" + id + "/77", null);
    }

    private int fromGem(Map<String, Download> documents, Integer quantity, Entry... entries) {
        return service.recordFromGem("T1", List.of(entries), documents, quantity, "https://gem");
    }

    private void arrives() { fromGem(Map.of(), null, extension("10", day(0) + " 10:00:00", NEW_END)); }

    private List<Long> ids() { return corrigenda.stream().map(TenderCorrigendum::getId).toList(); }

    private static int refused(Runnable action) { return assertThrows(CorrectionException.class, action::run).getStatus(); }

    private void stillCorrect(String step, String role, String username) {
        List<Long> open = rechecks.stream().filter(r -> r.getStep().equals(step) && "OPEN".equals(r.getStatus())).map(TenderRecheck::getId).toList();
        correctionService.confirmStillCorrect("T1", step, open, role, username);
    }

    // ── Arrival ──────────────────────────────────────────────────────────────

    @Test
    void theNewEndDateGoesToTheTenderAndSubmissionIsLocked() {
        assertNull(correctionService.submissionLock("T1"));
        assertEquals(2, fromGem(Map.of("11", new Download(PDF)), null, document("11", day(0) + " 10:05:00"),
                extension("10", day(0) + " 10:00:00", NEW_END)));

        assertEquals(NEW_END, tender.getDueDate());
        assertEquals("Yes", tender.getCorrigendumRemark());
        assertEquals("WAITING", tender.getCorrigendumState());
        assertEquals(OLD_END, corrigenda.get(0).getOldEndDate());
        assertEquals("Corrigendum_11.pdf", corrigenda.get(1).getFileName());
        assertTrue(files.containsKey("tenders/T1/Corrigendum_11.pdf"));
        assertTrue(correctionService.submissionLock("T1").contains("Reopen from step 1"));
        assertEquals(Boolean.TRUE, service.view("T1", MIS, "mis1").get("canDecide"));
        assertEquals(Boolean.FALSE, service.view("T1", EXEC, "exec1").get("canDecide"));
    }

    @Test
    void theSameEntriesAreStoredOnceAndAMissingDocumentIsFetchedLater() {
        Entry document = document("11", day(0) + " 10:05:00");
        assertEquals(1, fromGem(Map.of(), null, document));
        assertEquals(Map.of("11", false), service.knownOnGem("T1"));
        assertEquals("https://gem/bidding/bid/showcorrigendumpdf/11/77", TenderCorrigendumService.describe(corrigenda.get(0)).get("documentUrl"));

        service.decide("T1", false, ids(), MIS, "mis1");
        assertEquals(0, fromGem(Map.of("11", new Download(PDF)), null, document));
        assertEquals(1, corrigenda.size());
        assertEquals(Map.of("11", true), service.knownOnGem("T1"));
        // The document that came later does not ask the question again.
        assertNull(correctionService.submissionLock("T1"));
    }

    @Test
    void severalExtensionsFoundTogetherAreChained() {
        fromGem(Map.of(), null, extension("12", day(0) + " 12:00:00", NEW_END), extension("10", day(-3) + " 12:00:00", day(8) + " 18:00:00"));
        assertEquals(List.of(OLD_END, day(8) + " 18:00:00"), corrigenda.stream().map(TenderCorrigendum::getOldEndDate).toList());
        assertEquals(NEW_END, tender.getDueDate());
    }

    @Test
    void aBidImportedAfterItsExtensionKeepsItsDate() {
        tender.setDueDate(NEW_END);
        fromGem(Map.of(), null, extension("12", day(0) + " 12:00:00", NEW_END), extension("10", day(-3) + " 12:00:00", day(8) + " 18:00:00"));
        assertEquals(NEW_END, tender.getDueDate());
        assertNull(corrigenda.get(0).getOldEndDate(), "the date before the first extension is not known");
        assertEquals(day(8) + " 18:00:00", corrigenda.get(1).getOldEndDate());
    }

    @Test
    void anExtensionOlderThanTheDateOnTheTenderNeverMovesItBack() {
        tender.setDueDate(day(30) + " 18:00:00");
        arrives();
        assertEquals(day(30) + " 18:00:00", tender.getDueDate());
    }

    @Test
    void theQuantityOfTheTeamIsNotOverwritten() {
        fromGem(Map.of(), 350, document("11", day(0) + " 10:05:00"));
        assertEquals(300, tender.getBidQty());
        assertTrue(CorrigendumRules.changes(corrigenda.get(0)).contains("Quantity shown on GeM: 350"));
    }

    @Test
    void oneFromBeforeTheTenderStartedIsOnlyListed() {
        tender.setStartDate(day(-2) + " 09:00:00");
        fromGem(Map.of(), null, extension("10", day(-60) + " 10:00:00", day(-40) + " 18:00:00"));
        assertEquals(TenderCorrigendum.EARLIER, corrigenda.get(0).getStatus());
        assertNull(tender.getCorrigendumState());
        assertNull(correctionService.submissionLock("T1"));
        Map<String, Object> view = service.view("T1", MIS, "mis1");
        assertEquals(1, ((List<?>) view.get("corrigenda")).size());
        for (String key : List.of("waiting", "canDecide", "canReopenLater")) assertEquals(Boolean.FALSE, view.get(key), key);
        assertEquals(Boolean.FALSE, service.view("T1", EXEC, "exec1").get("canRequest"));
        assertEquals(409, refused(() -> service.request("T1", "please", EXEC, "exec1")));
        assertEquals(409, refused(() -> service.decide("T1", true, ids(), MIS, "mis1")));
    }

    @Test
    void onlyTheNewOneIsAskedAboutWhenOldOnesAreFoundWithIt() {
        tender.setStartDate(day(-2) + " 09:00:00");
        fromGem(Map.of(), null, extension("10", day(-60) + " 10:00:00", day(-40) + " 18:00:00"), extension("12", day(0) + " 12:00:00", NEW_END));
        assertEquals(List.of("EARLIER", "WAITING"), corrigenda.stream().map(TenderCorrigendum::getStatus).toList());
        assertEquals("WAITING", tender.getCorrigendumState());
        service.decide("T1", true, ids(), MIS, "mis1");
        assertEquals(List.of("EARLIER", "REOPENED"), corrigenda.stream().map(TenderCorrigendum::getStatus).toList());
    }

    @Test
    void whenTheStartIsNotKnownOrOnTheSameDayItIsAskedAbout() {
        tender.setStartDate(day(0) + " 15:00:00");
        arrives();
        assertEquals("WAITING", tender.getCorrigendumState());
        assertFalse(CorrigendumRules.isBeforeStart(day(-60) + " 10:00:00", new Tender()));
        Tender published = new Tender();
        published.setPublishDate(day(-2));
        assertTrue(CorrigendumRules.isBeforeStart(day(-3) + " 23:00:00", published));
    }

    // ── Continue without change ──────────────────────────────────────────────

    @Test
    void continueOpensTheSubmissionAtOnceAndChangesNothing() {
        arrives();
        assertEquals(403, refused(() -> service.decide("T1", false, ids(), EXEC, "exec1")));
        service.decide("T1", false, ids(), "Admin", "admin");
        assertNull(correctionService.submissionLock("T1"));
        assertNull(tender.getCorrigendumState());
        assertTrue(rechecks.isEmpty());
        assertEquals("admin", corrigenda.get(0).getDecidedBy());
        assertEquals(409, refused(() -> service.decide("T1", false, ids(), MIS, "mis1")));
    }

    @Test
    void continueCanStillBeTurnedIntoAReopen() {
        arrives();
        service.decide("T1", false, ids(), MIS, "mis1");
        assertEquals(Boolean.TRUE, service.view("T1", MIS, "mis1").get("canReopenLater"));
        service.decide("T1", true, ids(), MIS, "mis1");
        assertEquals(TenderCorrigendum.REOPENED, corrigenda.get(0).getStatus());
        assertNotNull(correctionService.submissionLock("T1"));
        assertEquals(Boolean.FALSE, service.view("T1", MIS, "mis1").get("canReopenLater"));
    }

    @Test
    void aCorrigendumThatArrivedMeanwhileIsAskedAboutAgain() {
        arrives();
        List<Long> seen = ids();
        fromGem(Map.of(), null, extension("10", day(0) + " 10:00:00", NEW_END), document("11", day(0) + " 11:00:00"));
        service.decide("T1", false, seen, MIS, "mis1");
        assertEquals("WAITING", tender.getCorrigendumState());
        assertNotNull(correctionService.submissionLock("T1"));
        assertEquals(409, refused(() -> service.decide("T1", true, List.of(99L), MIS, "mis1")));
    }

    // ── Reopen from step 1 ───────────────────────────────────────────────────

    @Test
    void reopenKeepsEveryValueAndChecksTheStepsInOrder() {
        arrives();
        service.decide("T1", true, ids(), MIS, "mis1");

        // Nothing a team entered was cleared.
        assertEquals("exec1", tender.getMisExecutive());
        assertEquals("Approved", tender.getSpecVerificationStatus());
        assertEquals("/docs/T1", tender.getWorkingPath());
        assertEquals("Approved", tender.getPaymentStatus());
        assertEquals(5000.0, tender.getEmdAmountActual());
        assertEquals(1000.0, tender.getMisFinalPrice());
        assertEquals("Approved", tender.getVerificationStatus());
        assertEquals("ASSIGNMENT:RECHECK,TECH_SPEC:QUEUED,BID_DOCS:QUEUED,EMD:QUEUED,PRICING:QUEUED,DOC_CHECK:QUEUED", tender.getCorrectionSteps());

        assertEquals(409, refused(() -> stillCorrect("TECH_SPEC", EXEC, "exec1")));
        assertEquals(409, refused(() -> correctionService.reopen("T1", "EMD", "x", EXEC, "exec1")));
        stillCorrect("ASSIGNMENT", MIS, "mis1");
        stillCorrect("TECH_SPEC", EXEC, "exec1");
        stillCorrect("BID_DOCS", EXEC, "exec1");
        stillCorrect("EMD", EXEC, "exec1");
        assertEquals("PRICING:RECHECK,DOC_CHECK:RECHECK", tender.getCorrectionSteps(), "both tracks of step 5 at the same time");
        stillCorrect("DOC_CHECK", MIS, "mis1");
        assertNotNull(correctionService.submissionLock("T1"));
        stillCorrect("PRICING", TPC, "tpc1");
        assertNull(correctionService.submissionLock("T1"));
        assertNull(tender.getCorrectionSteps());

        List<?> checks = (List<?>) ((Map<?, ?>) ((List<?>) service.view("T1", MIS, "mis1").get("corrigenda")).get(0)).get("checks");
        assertEquals(6, checks.size());
    }

    @Test
    void anUpdatedStepGoesToItsCheckerAndTheLaterStepsWait() {
        arrives();
        service.decide("T1", true, ids(), MIS, "mis1");
        stillCorrect("ASSIGNMENT", MIS, "mis1");
        stillCorrect("TECH_SPEC", EXEC, "exec1");
        stillCorrect("BID_DOCS", EXEC, "exec1");

        Long id = correctionService.reopen("T1", "EMD", "The EMD amount is higher now", EXEC, "exec1").getId();
        correctionService.submit("T1", id, Map.of("emdApplicable", "true", "emdAmountActual", "7000", "emdPaymentMode", "DD"), EXEC, "exec1");
        assertEquals("EMD:CHECKING,PRICING:QUEUED,DOC_CHECK:QUEUED", tender.getCorrectionSteps());
        assertEquals(5000.0, tender.getEmdAmountActual());
        correctionService.review("T1", id, true, "", Map.of(), MIS, "mis1");
        assertEquals(7000.0, tender.getEmdAmountActual());
        assertEquals("PRICING:RECHECK,DOC_CHECK:RECHECK", tender.getCorrectionSteps());
        assertEquals("UPDATED", rechecks.stream().filter(r -> r.getStep().equals("EMD")).findFirst().orElseThrow().getStatus());
    }

    @Test
    void theStepsTellWhyTheyAreCheckedAgain() {
        arrives();
        service.decide("T1", true, ids(), MIS, "mis1");
        Map<String, Map<?, ?>> steps = ((List<?>) correctionService.view("T1", EXEC, "exec1").get("steps")).stream().map(s -> (Map<?, ?>) s)
                .collect(Collectors.toMap(s -> (String) s.get("step"), s -> s));
        Map<?, ?> spec = (Map<?, ?>) steps.get("TECH_SPEC").get("recheck");
        assertEquals("Assignment", spec.get("waitsFor"));
        assertEquals(false, spec.get("canConfirm"));
        assertEquals(false, spec.get("canUpdate"));
        assertEquals(1, ((List<?>) spec.get("corrigenda")).size());
        assertEquals("QUEUED", steps.get("TECH_SPEC").get("state"));
    }

    @Test
    void unfinishedStepsGoOnAsUsual() {
        tender.setPricingStatus(null);
        tender.setMisFinalPrice(null);
        tender.setVerificationStatus(null);
        tender.setPaymentStatus("Pending");
        arrives();
        service.decide("T1", true, ids(), MIS, "mis1");
        assertEquals(List.of("ASSIGNMENT", "TECH_SPEC", "BID_DOCS"), rechecks.stream().map(TenderRecheck::getStep).toList());
    }

    @Test
    void anUnassignedTenderHasNothingToCheckAgain() {
        tender = new Tender();
        tender.setId("T1");
        tender.setStatus("Issued");
        tender.setMisExecutive("Unassigned");
        tender.setDueDate(OLD_END);
        arrives();
        assertEquals(Boolean.TRUE, service.view("T1", MIS, "mis1").get("canDecide"));
        assertTrue(service.waitingForDecision(MIS).isEmpty(), "asked on its own page only");
        assertTrue(service.decide("T1", true, ids(), MIS, "mis1").contains("No step is finished yet"));
        assertTrue(rechecks.isEmpty());
        assertNull(correctionService.submissionLock("T1"));
    }

    @Test
    void aSecondCorrigendumDuringAReopenAsksAgain() {
        arrives();
        service.decide("T1", true, ids(), MIS, "mis1");
        stillCorrect("ASSIGNMENT", MIS, "mis1");
        fromGem(Map.of("11", new Download(PDF)), null, document("11", day(0) + " 12:00:00"));
        assertTrue(correctionService.submissionLock("T1").contains("a corrigendum arrived"));

        service.decide("T1", true, List.of(2L), MIS, "mis1");
        assertEquals("ASSIGNMENT:RECHECK,TECH_SPEC:QUEUED,BID_DOCS:QUEUED,EMD:QUEUED,PRICING:QUEUED,DOC_CHECK:QUEUED", tender.getCorrectionSteps());
        stillCorrect("ASSIGNMENT", MIS, "mis1");
        // One click answers both reasons of a step.
        stillCorrect("TECH_SPEC", EXEC, "exec1");
        assertEquals("BID_DOCS:RECHECK,EMD:QUEUED,PRICING:QUEUED,DOC_CHECK:QUEUED", tender.getCorrectionSteps());
    }

    // ── Submitted, closed, past ──────────────────────────────────────────────

    @Test
    void aSubmittedBidCanBeReopenedAndItsFilingIsConfirmedLast() {
        tender.setStatus("Submitted");
        tender.setSubmissionStatus("Approved");
        arrives();
        service.decide("T1", true, ids(), MIS, "mis1");
        assertEquals("SUBMISSION", rechecks.get(rechecks.size() - 1).getStep());
        assertEquals(409, refused(() -> stillCorrect("SUBMISSION", MIS, "mis1")));
        stillCorrect("ASSIGNMENT", MIS, "mis1");
        for (String step : List.of("TECH_SPEC", "BID_DOCS", "EMD")) stillCorrect(step, EXEC, "exec1");
        stillCorrect("PRICING", MIS, "mis1");
        stillCorrect("DOC_CHECK", MIS, "mis1");
        stillCorrect("SUBMISSION", MIS, "mis1");
        assertNull(correctionService.submissionLock("T1"));
    }

    @Test
    void afterTheResultNothingIsAsked() {
        arrives();
        tender.setStatus("Awarded");
        Map<String, Object> view = service.view("T1", MIS, "mis1");
        assertEquals(Boolean.FALSE, view.get("canDecide"));
        assertEquals(Boolean.FALSE, view.get("waiting"));
        assertEquals(1, ((List<?>) view.get("corrigenda")).size(), "the history stays");
        assertEquals(409, refused(() -> service.decide("T1", true, ids(), MIS, "mis1")));
    }

    @Test
    void afterTheEndDateOnlyContinueIsLeft() {
        arrives();
        tender.setDueDate(day(-1) + " 18:00:00");
        assertNotNull(service.view("T1", MIS, "mis1").get("whyNotReopen"));
        assertEquals(409, refused(() -> service.decide("T1", true, ids(), MIS, "mis1")));
        service.decide("T1", false, ids(), MIS, "mis1");
        assertNull(correctionService.submissionLock("T1"));
    }

    @Test
    void aSkippedTenderShowsNothingUntilItIsBroughtBack() {
        tender.setStatus("Skipped");
        arrives();
        assertEquals(NEW_END, tender.getDueDate());
        assertTrue(((List<?>) service.view("T1", MIS, "mis1").get("corrigenda")).isEmpty());
        assertEquals(409, refused(() -> service.decide("T1", true, ids(), MIS, "mis1")));
        tender.setStatus("Participating");
        assertEquals(Boolean.TRUE, service.view("T1", MIS, "mis1").get("canDecide"));
    }

    // ── Requests of other teams ──────────────────────────────────────────────

    @Test
    void anotherTeamAsksAndMisTeamAnswers() {
        assertEquals(409, refused(() -> service.request("T1", "Terms changed", EXEC, "exec1")));
        arrives();
        assertEquals(400, refused(() -> service.request("T1", " ", EXEC, "exec1")));
        assertEquals(403, refused(() -> service.request("T1", "x", EXEC, "somebody")));
        service.request("T1", "Terms changed", CLEARANCE, "clear1");
        assertEquals(409, refused(() -> service.request("T1", "Again", EXEC, "exec1")));
        assertEquals("clear1", ((Map<?, ?>) service.waitingForDecision(MIS).get(0).get("request")).get("requestedBy"));
        assertTrue(service.waitingForDecision(EXEC).isEmpty());

        service.decide("T1", true, ids(), MIS, "mis1");
        assertEquals(TenderCorrigendumRequest.APPROVED, requests.get(0).getStatus());
        assertTrue(service.waitingForDecision(MIS).isEmpty());
    }

    @Test
    void aRequestAfterContinueIsAskedWithoutLockingTheSubmission() {
        arrives();
        service.decide("T1", false, ids(), MIS, "mis1");
        service.request("T1", "The warranty changed", EXEC, "exec1");
        assertNull(correctionService.submissionLock("T1"));
        assertEquals(1, service.waitingForDecision("Admin").size());
        assertEquals(Boolean.TRUE, service.view("T1", MIS, "mis1").get("canDecide"));
        service.decide("T1", false, ids(), MIS, "mis2");
        assertEquals(TenderCorrigendumRequest.REJECTED, requests.get(0).getStatus());
        assertEquals("mis1", corrigenda.get(0).getDecidedBy());
        assertTrue(rechecks.isEmpty());
    }

    // ── Added by hand ────────────────────────────────────────────────────────

    private TenderCorrigendum add(String end, String note, byte[] file, String role) {
        return service.add("T1", day(0), end, null, note, file == null ? null : "notice.pdf", file, "application/pdf", role, "mis1");
    }

    @Test
    void misTeamAddsACorrigendumByHand() {
        assertEquals(403, refused(() -> add(NEW_END, "", null, EXEC)));
        assertEquals(400, refused(() -> add("", " ", null, MIS)));
        assertEquals(400, refused(() -> add("soon", "", null, MIS)));
        assertEquals(400, refused(() -> add(day(-2), "", null, MIS)));
        assertEquals(400, refused(() -> add("", "", "<html>".getBytes(), MIS)));

        add(NEW_END.substring(0, 16).replace(' ', 'T'), "Warranty is 3 years", PDF, MIS);
        assertEquals(NEW_END, tender.getDueDate());
        assertEquals(TenderCorrigendum.MANUAL, corrigenda.get(0).getSource());
        assertTrue(files.containsKey("tenders/T1/Corrigendum_added_1.pdf"));
        assertNotNull(correctionService.submissionLock("T1"));
    }

    @Test
    void theSameCorrigendumFoundOnGemLaterIsNotAskedTwice() {
        add(NEW_END, "", PDF, MIS);
        service.decide("T1", false, ids(), MIS, "mis1");
        fromGem(Map.of("11", new Download(PDF)), null, document("11", day(0) + " 10:05:00"), extension("10", day(0) + " 10:00:00", NEW_END));
        assertEquals(3, corrigenda.size());
        assertNull(correctionService.submissionLock("T1"));

        fromGem(Map.of("12", new Download("%PDF-1.4 other".getBytes())), null, document("12", day(0) + " 11:00:00"));
        assertNotNull(correctionService.submissionLock("T1"));
    }

    @Test
    void everyActivityLineFitsItsColumn() {
        add("", "x".repeat(900), null, MIS);
        assertTrue(logs.stream().allMatch(l -> l.getDetails().length() <= 255));
    }
}
