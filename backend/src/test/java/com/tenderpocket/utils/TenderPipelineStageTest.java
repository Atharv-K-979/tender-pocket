package com.tenderpocket.utils;

import com.tenderpocket.models.Tender;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The Status page's stage rules (frontend/src/lib/tenderStatus.ts), step by step. */
class TenderPipelineStageTest {

    private static TenderPipelineStage stage(Tender t, String role) {
        return TenderPipelineStage.of(t, role, t.getTpcPurchasePrice());
    }

    /** A tender through technical clearance with its bid package ready and no EMD to pay. */
    private static Tender readyForPricing() {
        Tender t = new Tender();
        t.setMisExecutive("exec1");
        t.setSpecVerificationStatus("Approved");
        t.setWorkingPath("/tenders/T1");
        t.setEmdApplicable(false);
        return t;
    }

    @Test
    void aNewTenderWaitsForTheMisTeamToAssignAnExecutive() {
        Tender t = new Tender();
        assertEquals("ASSIGNMENT_PENDING", stage(t, "MIS Team").stageKey());
        assertEquals(1, stage(t, "MIS Team").stageNumber());
        assertTrue(stage(t, "MIS Team").needsAction());
        assertTrue(stage(t, "MIS TEAM").needsAction(), "the role read from the login token is upper case");
        assertFalse(stage(t, "Admin").needsAction());

        t.setMisExecutive("   ");
        assertEquals("ASSIGNMENT_PENDING", stage(t, "MIS Team").stageKey(), "a blank executive is no executive");
    }

    @Test
    void anAssignedTenderWaitsForItsSpecificationAndThenForClearance() {
        Tender t = new Tender();
        t.setMisExecutive("exec1");
        assertEquals("SPEC_GENERATION_PENDING", stage(t, "Tender Executive").stageKey());
        assertTrue(stage(t, "Tender Executive").needsAction());

        t.setSpecVerificationStatus("Pending");
        assertEquals("SPEC_CLEARANCE_PENDING", stage(t, "Clearance Team").stageKey());
        assertTrue(stage(t, "Clearance Team").needsAction());
        assertFalse(stage(t, "Tender Executive").needsAction());
    }

    @Test
    void aClearedTenderNeedsItsBidPackageThenItsEmd() {
        Tender t = new Tender();
        t.setMisExecutive("exec1");
        t.setSpecVerificationStatus("Approved");
        assertEquals("BID_DOCS_PREP", stage(t, "Tender Executive").stageKey());

        t.setWorkingPath("/tenders/T1");
        assertEquals("EMD_PAYMENT_READY", stage(t, "Tender Executive").stageKey());

        t.setPaymentStatus("Pending");
        assertEquals("EMD_APPROVAL_PENDING", stage(t, "MIS Team").stageKey());
        assertTrue(stage(t, "MIS Team").needsAction());

        t.setPaymentStatus("Approved");
        assertEquals(5, stage(t, "MIS Team").stageNumber());
    }

    @Test
    void anExemptEmdIsSkipped() {
        Tender t = readyForPricing();
        assertEquals(5, stage(t, "Admin").stageNumber());

        // An unknown EMD flag reads as false (the website receives false too): exempt.
        t.setEmdApplicable(null);
        t.setEmdRaw("Rs 50,000");
        assertEquals(5, stage(t, "Admin").stageNumber());

        // An applicable EMD must be paid, whatever its text says.
        t.setEmdApplicable(true);
        t.setEmdRaw("EMD: Exempted for MSE");
        assertEquals(4, stage(t, "Admin").stageNumber());
    }

    @Test
    void pricingIsRoutedThenPricedThenTheDocumentsAreAudited() {
        Tender t = readyForPricing();
        assertEquals("PRICING_ROUTING_PENDING", stage(t, "Tender Executive").stageKey());
        assertTrue(stage(t, "Tender Executive").needsAction());

        t.setPricingRoute("TPC");
        assertEquals("TPC_PRICING", stage(t, "TPC Pricing Team").stageKey());
        assertTrue(stage(t, "Admin").needsAction(), "Admin counts as the TPC team here, as on the page");

        t.setPricingRoute(null);
        t.setTpcPurchasePrice(500.0);
        assertEquals("MIS_PRICING", stage(t, "MIS Team").stageKey());

        t.setPricingStatus("Approved");
        assertEquals("DOC_VERIFICATION", stage(t, "MIS Team").stageKey());

        t.setVerificationStatus("Approved");
        assertEquals("READY_TO_SUBMIT", stage(t, "Tender Executive").stageKey());

        t.setSubmissionStatus("Pending");
        assertEquals("SUBMISSION_PENDING", stage(t, "MIS Team").stageKey());

        t.setSubmissionStatus("Approved");
        TenderPipelineStage submitted = stage(t, "MIS Team");
        assertEquals("SUBMITTED", submitted.stageKey());
        assertTrue(submitted.isSubmitted());
    }

    @Test
    void aTpcPriceTheRoleMayNotSeeDoesNotDecideTheRoute() {
        Tender t = readyForPricing();
        t.setTpcPurchasePrice(500.0);
        assertEquals("MIS_PRICING", TenderPipelineStage.of(t, "MIS Team", 500.0).stageKey());
        // The page of a role that may not see the price was given no price, so it saw no route.
        assertEquals("PRICING_ROUTING_PENDING", TenderPipelineStage.of(t, "Tender Executive", null).stageKey());
    }

    @Test
    void wonLostAndDeclinedTendersLeaveThePipeline() {
        Tender won = new Tender();
        won.setStatus("Awarded");
        assertTrue(stage(won, "Admin").isWon());
        assertEquals(7, stage(won, "Admin").stageNumber());

        Tender lost = new Tender();
        lost.setCurrentStage("LOST");
        assertTrue(stage(lost, "Admin").isLost());

        Tender wonAtLostStage = new Tender();
        wonAtLostStage.setCurrentStage("LOST");
        wonAtLostStage.setStatus("Won");
        assertTrue(stage(wonAtLostStage, "Admin").isWon());

        Tender declined = new Tender();
        declined.setStatus("Not Participating");
        assertTrue(stage(declined, "Admin").isDeclined());
        assertEquals(0, stage(declined, "Admin").stageNumber());
    }

    @Test
    void blankTextIsTrimmedAsJavaScriptDoes() {
        assertFalse(TenderPipelineStage.hasText("  ﻿\t"));
        assertTrue(TenderPipelineStage.hasText(" a "));
        assertFalse(TenderPipelineStage.hasText(null));
    }
}
