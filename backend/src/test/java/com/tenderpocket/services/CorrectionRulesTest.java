package com.tenderpocket.services;

import com.tenderpocket.models.Tender;
import com.tenderpocket.services.CorrectionRules.Effect;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static com.tenderpocket.services.CorrectionStep.*;
import static org.junit.jupiter.api.Assertions.*;

class CorrectionRulesTest {

    private static final Instant NOW = Instant.parse("2026-12-19T06:00:00Z");

    /** Every step before the submission is finished. */
    static Tender ready() {
        Tender t = new Tender();
        t.setId("T1");
        t.setTitle("Deep Freezer");
        t.setStatus("Participating");
        t.setCurrentStage("SUBMISSION_READY");
        t.setMisExecutive("exec1");
        t.setBidQty(300);
        t.setSpecVerificationStatus("Approved");
        t.setWorkingPath("/docs/T1");
        t.setEmdApplicable(true);
        t.setEmdAmountActual(5000.0);
        t.setEmdPaymentMode("DD");
        t.setPaymentStatus("Approved");
        t.setPricingStatus("Approved");
        t.setTpcPurchasePrice(900.0);
        t.setMisFinalPrice(1000.0);
        t.setVerificationStatus("Approved");
        t.setDueDate("2027-01-10");
        return t;
    }

    @Test
    void onlyTheStepsThatUsedTheCorrectedValuesAreCheckedAgain() {
        Tender t = ready();
        assertEquals(List.of(BID_DOCS, PRICING, DOC_CHECK), CorrectionRules.affected(t, ASSIGNMENT, new Effect(true, false, false)));
        assertEquals(List.of(TECH_SPEC, BID_DOCS, PRICING, DOC_CHECK), CorrectionRules.affected(t, ASSIGNMENT, new Effect(true, true, false)));
        assertEquals(List.of(), CorrectionRules.affected(t, ASSIGNMENT, new Effect(false, false, false)));
        assertEquals(List.of(BID_DOCS, PRICING, DOC_CHECK), CorrectionRules.affected(t, TECH_SPEC, new Effect(false, false, false)));
        assertEquals(List.of(DOC_CHECK), CorrectionRules.affected(t, BID_DOCS, new Effect(false, false, false)));
        assertEquals(List.of(), CorrectionRules.affected(t, EMD, new Effect(false, false, false)));
        assertEquals(List.of(BID_DOCS), CorrectionRules.affected(t, EMD, new Effect(false, false, true)));
        assertEquals(List.of(), CorrectionRules.affected(t, PRICING, new Effect(false, false, false)));
        assertEquals(List.of(), CorrectionRules.affected(t, DOC_CHECK, new Effect(false, false, false)));
    }

    @Test
    void unfinishedStepsAreNotCheckedAgain() {
        Tender t = ready();
        t.setVerificationStatus(null);
        t.setPricingStatus(null);
        t.setMisFinalPrice(null);
        assertEquals(List.of(BID_DOCS), CorrectionRules.affected(t, TECH_SPEC, new Effect(false, false, false)));
    }

    @Test
    void afterFilingTheSubmissionIsConfirmedAgain() {
        Tender t = ready();
        t.setSubmissionStatus("Approved");
        t.setStatus("Submitted");
        assertEquals(List.of(SUBMISSION), CorrectionRules.affected(t, PRICING, new Effect(false, false, false)));
        assertEquals(List.of(), CorrectionRules.affected(t, ASSIGNMENT, new Effect(false, false, false)));
        assertEquals(List.of(), CorrectionRules.affected(t, SUBMISSION, new Effect(false, false, false)));
    }

    @Test
    void whoMayReopen() {
        Tender t = ready();
        for (CorrectionStep step : List.of(ASSIGNMENT, TECH_SPEC, BID_DOCS, EMD, PRICING, DOC_CHECK)) {
            assertNull(CorrectionRules.whyMayNotReopen(t, step, "MIS Team", "mis1"));
            assertNull(CorrectionRules.whyMayNotReopen(t, step, "Admin", "admin"));
            assertNotNull(CorrectionRules.whyMayNotReopen(t, step, "Brochure Team", "b1"));
            assertEquals(List.of(TECH_SPEC, BID_DOCS, EMD).contains(step),
                    CorrectionRules.whyMayNotReopen(t, step, "Tender Executive", "exec1") == null, step.name());
            assertNotNull(CorrectionRules.whyMayNotReopen(t, step, "Tender Executive", "exec2"));
            assertEquals(step == PRICING, CorrectionRules.whyMayNotReopen(t, step, "TPC Pricing Team", "tpc") == null);
            assertEquals(step == TECH_SPEC, CorrectionRules.whyMayNotReopen(t, step, "Clearance Team", "c1") == null);
        }
        t.setSubmissionStatus("Pending");
        assertNotNull(CorrectionRules.whyMayNotReopen(t, EMD, "Tender Executive", "exec1"));
        assertNull(CorrectionRules.whyMayNotReopen(t, EMD, "MIS Team", "mis1"));
    }

    @Test
    void adminCorrectsTheAssignmentLikeMisTeamAndNoOtherStep() {
        Tender t = ready();
        assertTrue(CorrectionRules.mayCorrect(t, ASSIGNMENT, "MIS Team", "mis1"));
        assertTrue(CorrectionRules.mayCorrect(t, ASSIGNMENT, "Admin", "admin"));
        assertFalse(CorrectionRules.mayCorrect(t, ASSIGNMENT, "Tender Executive", "exec1"));
        for (CorrectionStep step : List.of(TECH_SPEC, BID_DOCS, EMD, PRICING, DOC_CHECK, SUBMISSION, OUTCOME)) {
            assertFalse(CorrectionRules.mayCorrect(t, step, "Admin", "admin"), step.name());
        }
    }

    @Test
    void aStepIsNotReopenedAfterTheDueDateOrBeforeItIsFinished() {
        Tender t = ready();
        assertNull(CorrectionRules.whyNotReopenable(t, EMD, NOW));
        assertNotNull(CorrectionRules.whyNotReopenable(t, SUBMISSION, NOW));
        t.setDueDate("2026-12-18");
        assertNotNull(CorrectionRules.whyNotReopenable(t, EMD, NOW));
        t.setDueDate("2026-12-19");
        assertNull(CorrectionRules.whyNotReopenable(t, EMD, NOW), "a date without a time lasts until the end of that day");
    }

    @Test
    void onlyTheOutcomeIsCorrectedOnceThereIsAResult() {
        Tender t = ready();
        t.setStatus("Awarded");
        t.setDueDate("2026-12-01");
        assertNull(CorrectionRules.whyNotReopenable(t, OUTCOME, NOW));
        assertNotNull(CorrectionRules.whyNotReopenable(t, PRICING, NOW));
    }
}
