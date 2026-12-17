package com.tenderpocket.utils;

import com.tenderpocket.models.Tender;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A tender's step in the 7-step workflow, as the Status page shows it: the same rules as
 * {@code resolveTenderStageDetails} in frontend/src/lib/tenderStatus.ts, limited to the fields the
 * page counts and filters by. Text comparisons are exact, as they are there.
 *
 * @param stageNumber 0 (not participating or skipped) or 1 to 7
 * @param needsAction the caller's role has to act on the tender at this step
 */
public record TenderPipelineStage(int stageNumber, String stageKey, boolean needsAction,
                                  boolean isWon, boolean isLost, boolean isSubmitted, boolean isDeclined) {

    private static final Set<String> PAST_STEP_3 = Set.of(
            "PAYMENT_APPROVAL", "EMD_PENDING", "EMD_PAYMENT", "EMD_PAYMENT_READY",
            "DUAL_TRACK", "DUAL_TRACK_ACTIVE", "TPC_PRICING", "MIS_PRICING",
            "DOC_VERIFICATION", "SUBMISSION_READY", "SUBMISSION_PENDING",
            "SUBMITTED", "WIN_LOSS_PENDING", "WON", "LOST");

    private static final Set<String> PAST_STEP_4 = Set.of(
            "DUAL_TRACK", "DUAL_TRACK_ACTIVE", "TPC_PRICING", "MIS_PRICING",
            "DOC_VERIFICATION", "SUBMISSION_READY", "SUBMISSION_PENDING",
            "SUBMITTED", "WIN_LOSS_PENDING", "WON", "LOST");

    private static final Pattern EMD_EXEMPT = Pattern.compile("exempt|nil|not applicable", Pattern.CASE_INSENSITIVE);
    private static final Pattern BID_DOCUMENTS = Pattern.compile("bid_documents_", Pattern.CASE_INSENSITIVE);
    private static final Pattern GENERATED_BID_DOCUMENTS = Pattern.compile("generated bid documents", Pattern.CASE_INSENSITIVE);

    /**
     * @param tender        the tender in list shape
     * @param role          the caller's role (compared ignoring case: the role read from the login token is upper case)
     * @param tpcPrice      the TPC purchase price as the caller sees it (null when the role may not see it)
     */
    public static TenderPipelineStage of(Tender tender, String role, Double tpcPrice) {
        if (tender == null) {
            return new TenderPipelineStage(0, "NEW_UNREVIEWED", true, false, false, false, false);
        }
        String r = role == null ? "" : role.trim();
        boolean clearanceRole = r.equalsIgnoreCase("Clearance Team") || r.equalsIgnoreCase("Specification Team");
        boolean tpcRole = r.equalsIgnoreCase("TPC Team") || r.equalsIgnoreCase("TPC Pricing Team") || r.equalsIgnoreCase("Admin");
        boolean misRole = r.equalsIgnoreCase("MIS Team");
        boolean executiveRole = r.equalsIgnoreCase("Tender Executive") || r.equalsIgnoreCase("Executive");

        String status = tender.getStatus();
        String outcome = tender.getOutcomeStatus();
        String stage = tender.getCurrentStage();
        String submission = tender.getSubmissionStatus();
        String spec = tender.getSpecVerificationStatus();
        String payment = tender.getPaymentStatus();
        String pricing = tender.getPricingStatus();
        String verification = tender.getVerificationStatus();

        boolean won = is(status, "Won") || is(status, "Awarded") || is(outcome, "Won")
                || (is(stage, "WON") && !is(status, "Not Awarded") && !is(status, "Lost"));
        if (won) {
            return new TenderPipelineStage(7, "WON", false, true, false, true, false);
        }
        boolean lost = is(status, "Lost") || is(status, "Not Awarded") || is(outcome, "Lost")
                || (is(stage, "LOST") && !is(status, "Awarded") && !is(status, "Won"));
        if (lost) {
            return new TenderPipelineStage(7, "LOST", false, false, true, true, false);
        }
        if (is(status, "Not Participating")) {
            return new TenderPipelineStage(0, "NOT_PARTICIPATING", false, false, false, false, true);
        }
        if (is(status, "Skipped")) {
            return new TenderPipelineStage(0, "SKIPPED", false, false, false, false, true);
        }

        boolean submittedToPortal = is(status, "Submitted") || is(status, "Filed")
                || (is(submission, "Approved") && (isEmpty(outcome) || is(outcome, "Pending")))
                || (is(stage, "WIN_LOSS_PENDING") && is(submission, "Approved"));

        // Step 1: Executive Assignment
        boolean step1 = submittedToPortal || hasText(tender.getMisExecutive());

        // Step 2: Technical Specification
        boolean specApproved = is(spec, "Approved") || !isEmpty(tender.getFinalTechSpecFilename());
        boolean step2 = submittedToPortal || (step1 && specApproved);

        // Step 3: Bid package
        String upperStage = stage == null ? "" : stage.toUpperCase(Locale.ROOT);
        boolean pastStep3 = PAST_STEP_3.contains(upperStage)
                || is(payment, "Pending") || is(payment, "Approved") || is(payment, "Exempt")
                || hasText(tender.getEmdBeneficiaryName())
                || is(pricing, "Approved")
                || is(verification, "Approved");
        boolean step3 = submittedToPortal || pastStep3 || (step2 && bidDocsGenerated(tender) && !is(verification, "Rejected"));

        // Step 4: EMD Payment
        boolean emdApplicable = Boolean.TRUE.equals(tender.getEmdApplicable())
                || is(stage, "PAYMENT_APPROVAL")
                || is(payment, "Pending")
                || hasText(tender.getEmdBeneficiaryName());
        boolean emdExempt = !emdApplicable && (Boolean.FALSE.equals(tender.getEmdApplicable())
                || is(payment, "Exempt")
                || (!isEmpty(tender.getEmdRaw()) && EMD_EXEMPT.matcher(tender.getEmdRaw()).find()));
        boolean pastStep4 = PAST_STEP_4.contains(upperStage) || is(pricing, "Approved") || is(verification, "Approved");
        boolean emdApproved = emdExempt || is(payment, "Approved") || pastStep4;
        boolean step4 = submittedToPortal || (step3 && emdApproved);

        // Step 5: Dual Track (pricing and document verification)
        Double finalPrice = tender.getMisFinalPrice();
        boolean pricingApproved = is(pricing, "Approved") || (finalPrice != null && finalPrice > 0);
        boolean docsVerified = is(verification, "Approved");
        boolean step5 = submittedToPortal || (step4 && pricingApproved && docsVerified);

        // Step 6: Final Submission
        boolean step6 = submittedToPortal || (step5 && (is(submission, "Approved") || is(status, "Submitted") || is(status, "Filed")));

        if (!step1) {
            return active(1, "ASSIGNMENT_PENDING", misRole);
        }
        if (!step2) {
            return is(spec, "Pending")
                    ? active(2, "SPEC_CLEARANCE_PENDING", clearanceRole)
                    : active(2, "SPEC_GENERATION_PENDING", executiveRole);
        }
        if (!step3) {
            return active(3, "BID_DOCS_PREP", executiveRole);
        }
        if (!step4) {
            return is(payment, "Pending") || is(stage, "PAYMENT_APPROVAL") || is(stage, "EMD_PENDING")
                    ? active(4, "EMD_APPROVAL_PENDING", misRole)
                    : active(4, "EMD_PAYMENT_READY", executiveRole);
        }
        if (!step5) {
            boolean pricingPending = !pricingApproved;
            boolean docsPending = !docsVerified;
            String route = tender.getPricingRoute();
            boolean tpcPriceSet = tpcPrice != null && tpcPrice != 0;
            boolean tpcRoute = is(route, "TPC") || is(stage, "TPC_PRICING");
            boolean misRoute = is(route, "MIS") || is(stage, "MIS_PRICING") || (tpcPrice != null && tpcPrice > 0);
            boolean routingPending = pricingPending && !tpcRoute && !misRoute && isEmpty(route) && !tpcPriceSet;

            if (routingPending) {
                return active(5, "PRICING_ROUTING_PENDING", executiveRole);
            }
            if (pricingPending && tpcRoute) {
                return active(5, "TPC_PRICING", tpcRole || (docsPending && misRole));
            }
            if (pricingPending && misRoute) {
                return active(5, "MIS_PRICING", misRole);
            }
            if (!pricingPending && docsPending) {
                return active(5, "DOC_VERIFICATION", misRole);
            }
            return active(5, "DUAL_TRACK_ACTIVE", (pricingPending && (misRole || tpcRole)) || (docsPending && misRole));
        }
        if (!step6) {
            return is(submission, "Pending") || is(stage, "SUBMISSION_PENDING")
                    ? active(6, "SUBMISSION_PENDING", misRole)
                    : active(6, "READY_TO_SUBMIT", executiveRole);
        }
        return new TenderPipelineStage(7, "SUBMITTED", false, false, false, true, false);
    }

    private static TenderPipelineStage active(int stageNumber, String stageKey, boolean needsAction) {
        return new TenderPipelineStage(stageNumber, stageKey, needsAction, false, false, false, false);
    }

    private static boolean bidDocsGenerated(Tender tender) {
        if (hasText(tender.getWorkingPath())) {
            return true;
        }
        String docs = tender.getDownloadedDocs() == null ? "" : tender.getDownloadedDocs();
        return BID_DOCUMENTS.matcher(docs).find() || GENERATED_BID_DOCUMENTS.matcher(docs).find();
    }

    private static boolean is(String value, String expected) {
        return expected.equals(value);
    }

    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty();
    }

    /** Not empty after trimming whitespace, as JavaScript's trim() does. */
    static boolean hasText(String value) {
        if (value == null) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c) && c != '﻿') {
                return true;
            }
        }
        return false;
    }
}
