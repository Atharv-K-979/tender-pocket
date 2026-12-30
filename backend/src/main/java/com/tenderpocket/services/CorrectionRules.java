package com.tenderpocket.services;

import com.tenderpocket.config.WorkflowPermissions;
import com.tenderpocket.models.Tender;
import com.tenderpocket.notifications.PendingWorkResolver;
import com.tenderpocket.utils.TenderDateSort;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The rules of "Reopen for correction" that depend only on the tender and the caller: which steps are
 * finished, who may reopen, correct and check a step, and which finished steps a correction affects.
 */
public final class CorrectionRules {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Pattern BID_DOCUMENTS = Pattern.compile("(?i)bid_documents_|generated bid documents");

    /** Names that stand for a whole team, not a person, in the assigned-member fields. */
    private static final Set<String> TEAM_QUEUES = Set.of(
            "misteam", "mis team", "mis", "mis executive", "clearance", "clearance team", "specification",
            "specification team", "tpc", "tpc team", "tpc pricing", "tpc pricing team", "unassigned", "none");

    private CorrectionRules() {}

    // ── The tender ───────────────────────────────────────────────────────────

    /** The executive marked the bid as filed on the portal (MIS Team may still have to confirm it). */
    public static boolean isFiled(Tender t) {
        return in(t.getStatus(), "Submitted", "Filed") || in(t.getSubmissionStatus(), "Pending", "Approved")
                || in(t.getCurrentStage(), "SUBMISSION_PENDING", "SUBMITTED", "WIN_LOSS_PENDING") || hasResult(t);
    }

    public static boolean hasResult(Tender t) {
        return in(t.getStatus(), "Won", "Awarded", "Lost", "Not Awarded")
                || in(t.getOutcomeStatus(), "Won", "Lost") || in(t.getCurrentStage(), "WON", "LOST");
    }

    /** Declined or given up. */
    public static boolean isClosed(Tender t) {
        return in(t.getStatus(), "Not Participating", "NON_PARTICIPATING", "Missed Opportunity")
                || eq(t.getCurrentStage(), "UNABLE_TO_SUBMIT");
    }

    /** The same checks as the step cards of the tender page: a step counts as finished once it has its tick. */
    public static boolean isFinished(Tender t, CorrectionStep step) {
        boolean filed = in(t.getStatus(), "Submitted", "Filed") || eq(t.getSubmissionStatus(), "Approved") || hasResult(t);
        boolean spec = filed || eq(t.getSpecVerificationStatus(), "Approved") || !blank(t.getFinalTechSpecFilename());
        boolean bidDocs = filed || (spec && (!blank(t.getWorkingPath())
                || (t.getDownloadedDocs() != null && BID_DOCUMENTS.matcher(t.getDownloadedDocs()).find())));
        return switch (step) {
            case ASSIGNMENT -> !PendingWorkResolver.assignedExecutive(t).isEmpty();
            case TECH_SPEC -> spec;
            case BID_DOCS -> bidDocs;
            case EMD -> filed || (bidDocs && (isEmdExempt(t) || eq(t.getPaymentStatus(), "Approved")));
            case PRICING -> filed || eq(t.getPricingStatus(), "Approved") || positive(t.getMisFinalPrice());
            case DOC_CHECK -> filed || eq(t.getVerificationStatus(), "Approved");
            case SUBMISSION -> eq(t.getSubmissionStatus(), "Approved");
            case OUTCOME -> hasResult(t);
        };
    }

    public static boolean isEmdExempt(Tender t) {
        return Boolean.FALSE.equals(t.getEmdApplicable()) || eq(t.getPaymentStatus(), "Exempt")
                || (t.getEmd() != null && t.getEmd() == 0.0);
    }

    /**
     * The last moment of the due date: the stored time when there is one, otherwise the end of that day
     * (India time). Null when the tender has no readable due date.
     */
    public static Instant dueAt(Tender t) {
        long key = TenderDateSort.key(t.getDueDate());
        if (key == TenderDateSort.UNKNOWN) return null;
        ZonedDateTime due = Instant.ofEpochMilli(key).atZone(IST);
        if (due.toLocalTime().equals(LocalTime.MIDNIGHT)) due = due.toLocalDate().plusDays(1).atStartOfDay(IST);
        return due.toInstant();
    }

    /**
     * Why this step cannot be reopened now whoever asks, or null when it can. The outcome is known only
     * after the due date, so the due date does not stop its correction.
     */
    public static String whyNotReopenable(Tender t, CorrectionStep step, Instant now) {
        if (TenderCancelService.isSkipped(t)) return "This tender is skipped.";
        if (isClosed(t)) {
            return "This tender is closed, so its steps cannot be reopened.";
        }
        if (!isFinished(t, step)) return step.getLabel() + " is not finished yet, so it can still be changed as usual.";
        if (step == CorrectionStep.OUTCOME) return null;
        if (hasResult(t)) return "The result of this tender is already recorded, so only the outcome can be corrected.";
        Instant due = dueAt(t);
        if (due != null && !now.isBefore(due)) return "The due date of this tender has passed, so its steps can no longer be reopened.";
        return null;
    }

    // ── Who ──────────────────────────────────────────────────────────────────

    public static boolean isAssignedExecutive(Tender t, String username) {
        String executive = PendingWorkResolver.assignedExecutive(t);
        return !executive.isEmpty() && username != null && executive.equalsIgnoreCase(username.trim());
    }

    /** Why this user may not reopen this step, or null when they may. */
    public static String whyMayNotReopen(Tender t, CorrectionStep step, String role, String username) {
        String canonical = WorkflowPermissions.canonicalRole(role);
        if ("MIS Team".equals(canonical) || "Admin".equals(canonical)) return null;
        if (isFiled(t)) return "The bid is already on the portal, so only MIS Team or Admin can reopen a step.";
        boolean allowed = switch (canonical) {
            case "Tender Executive" -> isAssignedExecutive(t, username)
                    && EnumSet.of(CorrectionStep.TECH_SPEC, CorrectionStep.BID_DOCS, CorrectionStep.EMD).contains(step);
            case "TPC Pricing Team" -> step == CorrectionStep.PRICING && positive(t.getTpcPurchasePrice());
            case "Clearance Team" -> step == CorrectionStep.TECH_SPEC;
            default -> false;
        };
        return allowed ? null : "Your login cannot reopen this step.";
    }

    /**
     * Reopening never changes who edits a step: the people who fill it in today correct it. The one
     * exception is the assignment, which Admin may also correct (change the executive, products, quantity).
     */
    public static boolean mayCorrect(Tender t, CorrectionStep step, String role, String username) {
        String canonical = WorkflowPermissions.canonicalRole(role);
        boolean mis = "MIS Team".equals(canonical);
        return switch (step) {
            case ASSIGNMENT -> mis || "Admin".equals(canonical);
            case TECH_SPEC, BID_DOCS, EMD -> "Tender Executive".equals(canonical) && isAssignedExecutive(t, username);
            case PRICING -> mis ? isAssignee(username, t.getAssignedMisMember())
                    : "TPC Pricing Team".equals(canonical) && positive(t.getTpcPurchasePrice());
            case DOC_CHECK -> mis && isAssignee(username, firstOf(t.getAssignedMisMemberDocs(), t.getAssignedMisMember()));
            case SUBMISSION, OUTCOME -> mis
                    && isAssignee(username, firstOf(t.getAssignedMisMemberSubmission(), t.getAssignedMisMember()));
        };
    }

    /** Whether a correction made by this role goes to the step's checker first. */
    public static boolean needsCheck(CorrectionStep step, String correctedByRole) {
        return switch (step) {
            case TECH_SPEC, EMD -> true;
            // MIS Team sets the final price itself, as today; a price from the TPC team goes to MIS Team.
            case PRICING -> !"MIS Team".equals(WorkflowPermissions.canonicalRole(correctedByRole));
            default -> false;
        };
    }

    public static boolean mayCheck(Tender t, CorrectionStep step, String role, String username) {
        String canonical = WorkflowPermissions.canonicalRole(role);
        return switch (step) {
            case TECH_SPEC -> "Clearance Team".equals(canonical) && isAssignee(username, t.getAssignedMisMemberSpec());
            case EMD -> "MIS Team".equals(canonical)
                    && isAssignee(username, firstOf(t.getAssignedMisMemberEmd(), t.getAssignedMisMember()));
            case PRICING -> "MIS Team".equals(canonical) && isAssignee(username, t.getAssignedMisMember());
            default -> false;
        };
    }

    /** An empty or team name means anyone of the team; otherwise only that person. */
    static boolean isAssignee(String username, String assigned) {
        if (blank(username)) return false;
        if (blank(assigned) || TEAM_QUEUES.contains(assigned.trim().toLowerCase(Locale.ROOT).replace('_', ' '))) return true;
        return assigned.trim().equalsIgnoreCase(username.trim());
    }

    // ── What else has to be checked again ────────────────────────────────────

    /** What a correction changed, as far as other steps depend on it. */
    public record Effect(boolean quantities, boolean products, boolean emdApplicability) {
        /** The widest effect a correction of a step can have, shown before anything was changed. */
        public static final Effect WIDEST = new Effect(true, true, true);
    }

    /** The finished steps that used the corrected values, in step order. */
    public static List<CorrectionStep> affected(Tender t, CorrectionStep step, Effect effect) {
        EnumSet<CorrectionStep> steps = EnumSet.noneOf(CorrectionStep.class);
        boolean bidChanged = true;
        switch (step) {
            case ASSIGNMENT -> {
                bidChanged = effect.quantities() || effect.products();
                if (bidChanged) steps.addAll(EnumSet.of(CorrectionStep.BID_DOCS, CorrectionStep.PRICING, CorrectionStep.DOC_CHECK));
                if (effect.products()) steps.add(CorrectionStep.TECH_SPEC);
            }
            case TECH_SPEC -> steps.addAll(EnumSet.of(CorrectionStep.BID_DOCS, CorrectionStep.PRICING, CorrectionStep.DOC_CHECK));
            case BID_DOCS -> steps.add(CorrectionStep.DOC_CHECK);
            case EMD -> { if (effect.emdApplicability()) steps.add(CorrectionStep.BID_DOCS); }
            default -> { }
        }
        // The bid on the portal has to be revised too, and MIS Team confirms that filing again.
        if (bidChanged && step != CorrectionStep.SUBMISSION && step != CorrectionStep.OUTCOME) steps.add(CorrectionStep.SUBMISSION);
        return steps.stream().filter(s -> isFinished(t, s)).toList();
    }

    // ── Small helpers ────────────────────────────────────────────────────────

    static boolean positive(Double d) { return d != null && d > 0; }

    static boolean blank(String s) { return s == null || s.isBlank(); }

    static boolean eq(String a, String b) { return a != null && a.trim().equalsIgnoreCase(b); }

    private static boolean in(String value, String... options) {
        for (String option : options) if (eq(value, option)) return true;
        return false;
    }

    static String firstOf(String a, String b) { return blank(a) ? b : a; }
}
