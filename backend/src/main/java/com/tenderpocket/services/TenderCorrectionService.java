package com.tenderpocket.services;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tenderpocket.cache.DataVersion;
import com.tenderpocket.config.WorkflowPermissions;
import com.tenderpocket.models.ActivityLog;
import com.tenderpocket.models.StatusHistory;
import com.tenderpocket.models.Tender;
import com.tenderpocket.models.TenderApprovalRequest;
import com.tenderpocket.models.TenderCorrection;
import com.tenderpocket.models.TenderCorrigendum;
import com.tenderpocket.models.TenderRecheck;
import com.tenderpocket.models.TenderWorkflowStage;
import com.tenderpocket.models.TenderWorkflowState;
import com.tenderpocket.repositories.ActivityLogRepository;
import com.tenderpocket.repositories.StatusHistoryRepository;
import com.tenderpocket.repositories.TenderApprovalRepository;
import com.tenderpocket.repositories.TenderCorrectionRepository;
import com.tenderpocket.repositories.TenderCorrigendumRepository;
import com.tenderpocket.repositories.TenderRecheckRepository;
import com.tenderpocket.repositories.TenderRepository;
import com.tenderpocket.repositories.TenderWorkflowStateRepository;
import com.tenderpocket.repositories.UserRepository;
import com.tenderpocket.services.TenderProductLines.Line;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Reopen for correction: a finished step is unlocked without moving the tender back. The corrected values
 * are written to the tender only when the correction is done (after the step's usual checker approved it,
 * where it has one). Finished steps that used those values then wait for "Still correct" or their own
 * correction, and final submission stays locked until nothing is open.
 *
 * After a corrigendum the whole tender can be reopened from step 1 (see TenderCorrigendumService): every
 * finished step is then checked again the same way, one after the other.
 */
@Service
public class TenderCorrectionService {

    private static final int MAX_REASON = 300;
    private static final int MAX_TEXT = 1000;
    private static final int MAX_FIELD = 255;
    private static final List<String> ACTIVE =
            List.of(TenderCorrection.OPEN, TenderCorrection.CHECKING, TenderCorrection.RETURNED);
    private static final ObjectMapper JSON = new ObjectMapper();

    /** A refused action, with the HTTP status to answer. */
    public static class CorrectionException extends RuntimeException {
        private final int status;
        public CorrectionException(int status, String message) {
            super(message);
            this.status = status;
        }
        public int getStatus() { return status; }
    }

    @Autowired private TenderRepository tenderRepository;
    @Autowired private TenderCorrectionRepository correctionRepository;
    @Autowired private TenderRecheckRepository recheckRepository;
    @Autowired private TenderCorrigendumRepository corrigendumRepository;
    @Autowired private TenderWorkflowStateRepository workflowStateRepository;
    @Autowired private TenderApprovalRepository approvalRepository;
    @Autowired private TenderProductService productService;
    @Autowired private UserRepository userRepository;
    @Autowired private ActivityLogRepository activityLogRepository;
    @Autowired private StatusHistoryRepository statusHistoryRepository;

    @PersistenceContext
    private EntityManager entityManager;

    // ── Read by the rest of the application ─────────────────────────────────

    /** Why the bid cannot be submitted now, or null when nothing is open. */
    public String submissionLock(String tenderId) {
        List<TenderCorrection> active = correctionRepository.findByTenderIdAndStatusIn(tenderId, ACTIVE);
        List<TenderRecheck> rechecks = recheckRepository.findByTenderIdAndStatusOrderByIdAsc(tenderId, TenderRecheck.OPEN);
        return lockText(corrigendumRepository.existsByTenderIdAndStatus(tenderId, TenderCorrigendum.WAITING), active, rechecks);
    }

    private static String lockText(boolean corrigendumWaiting, List<TenderCorrection> active, List<TenderRecheck> rechecks) {
        if (corrigendumWaiting) {
            return "Final submission is locked: a corrigendum arrived. MIS Team or Admin must first choose "
                    + "\"Reopen from step 1\" or \"Continue without change\".";
        }
        if (active.isEmpty() && rechecks.isEmpty()) return null;
        Set<String> correcting = new TreeSet<>(Comparator.comparing(TenderCorrectionService::order));
        active.forEach(c -> correcting.add(c.getStep()));
        Set<String> checking = new TreeSet<>(Comparator.comparing(TenderCorrectionService::order));
        rechecks.stream().map(TenderRecheck::getStep).filter(s -> !correcting.contains(s)).forEach(checking::add);
        List<String> parts = new ArrayList<>();
        if (!correcting.isEmpty()) parts.add("being corrected: " + labels(correcting));
        if (!checking.isEmpty()) parts.add("to check again: " + labels(checking));
        return "Final submission is locked until every correction is finished (" + String.join("; ", parts) + ").";
    }

    /** The correction of this step that is with its owner, if any. */
    public Optional<TenderCorrection> withOwner(String tenderId, CorrectionStep step) {
        return correctionRepository.findByTenderIdAndStatusIn(tenderId, ACTIVE).stream()
                .filter(c -> step.name().equals(c.getStep()) && c.isWithOwner()).findFirst();
    }

    /** The corrections waiting for a check, oldest first, that this caller may check (Admin sees all). */
    public List<Map<String, Object>> waitingForCheck(String role, String username) {
        boolean admin = "Admin".equals(WorkflowPermissions.canonicalRole(role));
        List<TenderCorrection> waiting = correctionRepository.findByStatusOrderBySubmittedAtAsc(TenderCorrection.CHECKING);
        Map<String, Tender> tenders = tenderRepository.findAllById(
                        waiting.stream().map(TenderCorrection::getTenderId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Tender::getId, t -> t));
        List<Map<String, Object>> out = new ArrayList<>();
        for (TenderCorrection c : waiting) {
            Tender t = tenders.get(c.getTenderId());
            if (t == null || TenderCancelService.isSkipped(t)) continue;
            if (!admin && !CorrectionRules.mayCheck(t, step(c), role, username)) continue;
            Map<String, Object> item = describe(c, List.of(), role);
            item.put("tenderId", t.getId());
            item.put("tenderTitle", t.getProductNameAsPerTender() != null && !t.getProductNameAsPerTender().isBlank()
                    ? t.getProductNameAsPerTender() : t.getTitle());
            item.put("tenderRefNo", t.getRefNo());
            item.put("tenderAuthority", t.getAuthority());
            Instant due = CorrectionRules.dueAt(t);
            item.put("dueAt", due == null ? null : due.toString());
            out.add(item);
        }
        return out;
    }

    /** Everything the tender page shows about corrections, for this caller. */
    @Transactional(readOnly = true)
    public Map<String, Object> view(String tenderId, String role, String username) {
        Tender t = tenderRepository.findById(tenderId).orElseThrow(() -> new CorrectionException(404, "Tender not found."));
        String canonical = WorkflowPermissions.canonicalRole(role);
        if ("Tender Executive".equals(canonical) && !CorrectionRules.isAssignedExecutive(t, username)) {
            throw new CorrectionException(403, "This tender is not assigned to you.");
        }
        List<CorrectionStep> visible = switch (canonical) {
            case "MIS Team", "Admin", "Tender Executive", "TPC Pricing Team" -> List.of(CorrectionStep.values());
            case "Clearance Team" -> List.of(CorrectionStep.TECH_SPEC);
            default -> List.of();
        };

        List<TenderCorrection> all = correctionRepository.findByTenderIdOrderByIdDesc(tenderId);
        List<TenderRecheck> rechecks = recheckRepository.findByTenderIdOrderByIdAsc(tenderId);
        List<TenderCorrection> active = all.stream().filter(TenderCorrection::isActive).toList();
        List<TenderRecheck> openRechecks = rechecks.stream().filter(r -> TenderRecheck.OPEN.equals(r.getStatus())).toList();
        Map<Long, TenderCorrection> byId = all.stream().collect(Collectors.toMap(TenderCorrection::getId, c -> c));
        List<TenderCorrigendum> corrigenda = corrigendumRepository.findByTenderIdOrderByPublishedAtDescIdDesc(tenderId);
        Instant now = Instant.now();

        List<Map<String, Object>> steps = new ArrayList<>();
        for (CorrectionStep step : visible) {
            TenderCorrection correction = active.stream().filter(c -> step.name().equals(c.getStep())).findFirst().orElse(null);
            List<TenderRecheck> due = openRechecks.stream().filter(r -> step.name().equals(r.getStep())).toList();
            CorrectionStep earlier = waitsFor(step, active, openRechecks);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("step", step.name());
            item.put("label", step.getLabel());
            item.put("circle", step.getCircle());
            item.put("finished", CorrectionRules.isFinished(t, step));
            item.put("state", stateOf(correction, !due.isEmpty(), earlier != null));
            item.put("canReopen", correction == null && due.isEmpty()
                    && CorrectionRules.whyNotReopenable(t, step, now) == null
                    && CorrectionRules.whyMayNotReopen(t, step, role, username) == null);
            item.put("checkAgain", CorrectionRules.affected(t, step, CorrectionRules.Effect.WIDEST).stream()
                    .map(CorrectionStep::getLabel).toList());
            item.put("checkedBy", checkerName(step));
            if (correction != null) {
                Map<String, Object> c = describe(correction, List.of(), role);
                boolean canCorrect = correction.isWithOwner() && CorrectionRules.mayCorrect(t, step, role, username);
                boolean canCheck = TenderCorrection.CHECKING.equals(correction.getStatus())
                        && CorrectionRules.mayCheck(t, step, role, username);
                c.put("canCorrect", canCorrect);
                c.put("canCheck", canCheck);
                c.put("canCancel", mayCancel(correction, t, step, role, username));
                if (canCorrect || canCheck) c.put("values", formValues(t, step, correction, role));
                item.put("correction", c);
            }
            if (!due.isEmpty()) {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("ids", due.stream().map(TenderRecheck::getId).toList());
                r.put("because", due.stream().map(x -> byId.get(x.getCorrectionId())).filter(Objects::nonNull)
                        .map(c -> describe(c, List.of(), role)).toList());
                Set<Long> reopenedBy = due.stream().map(TenderRecheck::getCorrigendumId).filter(Objects::nonNull).collect(Collectors.toSet());
                r.put("corrigenda", corrigenda.stream().filter(x -> reopenedBy.contains(x.getDecisionId()))
                        .map(TenderCorrigendumService::describe).toList());
                r.put("waitsFor", earlier == null ? null : earlier.getLabel());
                boolean owner = CorrectionRules.mayCorrect(t, step, role, username);
                boolean othersOpen = step == CorrectionStep.SUBMISSION && othersOpen(active, openRechecks);
                r.put("canConfirm", owner && correction == null && !othersOpen && earlier == null);
                r.put("waitsForOthers", othersOpen);
                r.put("canUpdate", owner && correction == null && earlier == null && step != CorrectionStep.SUBMISSION
                        && CorrectionRules.whyNotReopenable(t, step, now) == null);
                item.put("recheck", r);
            }
            steps.add(item);
        }

        Set<String> visibleNames = visible.stream().map(Enum::name).collect(Collectors.toSet());
        Map<Long, List<TenderRecheck>> recheckOf = rechecks.stream().filter(r -> r.getCorrectionId() != null)
                .collect(Collectors.groupingBy(TenderRecheck::getCorrectionId));
        List<Map<String, Object>> history = all.stream().filter(c -> visibleNames.contains(c.getStep()))
                .map(c -> describe(c, recheckOf.getOrDefault(c.getId(), List.of()), role)).toList();

        Instant dueAt = CorrectionRules.dueAt(t);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        out.put("steps", steps);
        out.put("history", history);
        out.put("dueAt", dueAt == null ? null : dueAt.toString());
        out.put("filed", CorrectionRules.isFiled(t));
        out.put("submissionLock", visible.isEmpty() ? null
                : lockText(corrigenda.stream().anyMatch(TenderCorrigendum::isWaiting), active, openRechecks));
        return out;
    }

    // ── Reopen, cancel ───────────────────────────────────────────────────────

    @Transactional
    public TenderCorrection reopen(String tenderId, String stepName, String reason, String role, String username) {
        CorrectionStep step = CorrectionStep.of(stepName);
        if (step == null) throw new CorrectionException(400, "Unknown step.");
        String text = clean(reason, MAX_REASON);
        Tender t = lockTender(tenderId);
        if (text.isEmpty()) throw new CorrectionException(400, "Please write in one line why this step is reopened.");

        // The owner of a step that has to be checked again may always correct it, also after filing.
        List<TenderCorrection> active = correctionRepository.findByTenderIdAndStatusIn(tenderId, ACTIVE);
        List<TenderRecheck> openRechecks = recheckRepository.findByTenderIdAndStatusOrderByIdAsc(tenderId, TenderRecheck.OPEN);
        boolean answersRecheck = openRechecks.stream()
                .anyMatch(r -> step.name().equals(r.getStep())) && CorrectionRules.mayCorrect(t, step, role, username);
        String whyNotWho = answersRecheck ? null : CorrectionRules.whyMayNotReopen(t, step, role, username);
        if (whyNotWho != null) throw new CorrectionException(403, whyNotWho);
        String whyNot = CorrectionRules.whyNotReopenable(t, step, Instant.now());
        if (whyNot != null) throw new CorrectionException(409, whyNot);
        if (active.stream().anyMatch(c -> step.name().equals(c.getStep()))) {
            throw new CorrectionException(409, step.getLabel() + " is already reopened for correction.");
        }
        requireItsTurn(step, active, openRechecks);

        TenderCorrection c = new TenderCorrection();
        c.setTenderId(tenderId);
        c.setStep(step.name());
        c.setReason(text);
        c.setReopenedBy(username);
        c.setReopenedRole(WorkflowPermissions.canonicalRole(role));
        c.setReopenedAt(LocalDateTime.now());
        c.setAfterFiling(CorrectionRules.isFiled(t));
        c.setOldValues(json(currentValues(t, step)));
        c = correctionRepository.save(c);
        refreshTenderMark(t);
        log(username, role, "Reopened Step for Correction", tenderId,
                step.getLabel() + " reopened." + (step == CorrectionStep.PRICING ? "" : " Reason: " + text));
        return c;
    }

    /** Offered until something was changed: the step is finished again exactly as it was. */
    @Transactional
    public TenderCorrection cancel(String tenderId, Long correctionId, String role, String username) {
        Tender t = lockTender(tenderId);
        TenderCorrection c = active(tenderId, correctionId);
        CorrectionStep step = step(c);
        if (c.isFilesChanged()) {
            throw new CorrectionException(409, "A new version was already generated, so this correction can no longer be cancelled. Finish it instead.");
        }
        if (!mayCancel(c, t, step, role, username)) {
            throw new CorrectionException(c.isWithOwner() ? 403 : 409, c.isWithOwner()
                    ? "Your login cannot cancel this correction."
                    : "This correction is with the checker, so it can no longer be cancelled.");
        }
        c.setStatus(TenderCorrection.CANCELLED);
        close(c, username);
        refreshTenderMark(t);
        log(username, role, "Cancelled Correction", tenderId, step.getLabel() + ": correction cancelled; nothing was changed.");
        return c;
    }

    private static boolean mayCancel(TenderCorrection c, Tender t, CorrectionStep step, String role, String username) {
        if (!c.isWithOwner() || c.isFilesChanged()) return false;
        String canonical = WorkflowPermissions.canonicalRole(role);
        return "MIS Team".equals(canonical) || "Admin".equals(canonical)
                || (username != null && username.equalsIgnoreCase(c.getReopenedBy()))
                || CorrectionRules.mayCorrect(t, step, role, username);
    }

    // ── Correct, check ───────────────────────────────────────────────────────

    /** The owner's corrected values. They go to the step's checker, or are final where there is none. */
    @Transactional
    public TenderCorrection submit(String tenderId, Long correctionId, Map<String, Object> body, String role, String username) {
        Tender t = lockTender(tenderId);
        TenderCorrection c = active(tenderId, correctionId);
        CorrectionStep step = step(c);
        if (!c.isWithOwner()) throw new CorrectionException(409, "This correction is already with the checker.");
        if (!CorrectionRules.mayCorrect(t, step, role, username)) {
            throw new CorrectionException(403, "Your login cannot correct this step.");
        }

        LocalDateTime now = LocalDateTime.now();
        List<String> changes = new ArrayList<>();
        Map<String, Object> values = switch (step) {
            case ASSIGNMENT -> assignmentValues(t, body, changes);
            case TECH_SPEC, BID_DOCS -> documentValues(t, step, c, changes);
            case EMD -> emdValues(t, c, body, changes);
            case PRICING -> pricingValues(t, body, role, changes);
            case DOC_CHECK, SUBMISSION -> confirmationValues(step, body, changes);
            case OUTCOME -> outcomeValues(t, body, changes);
        };
        if (changes.isEmpty()) {
            throw new CorrectionException(400, "Nothing was changed. Change the wrong value, or use Cancel correction.");
        }

        c.setNewValues(json(values));
        c.setChanges(String.join("\n", changes));
        c.setSubmittedBy(username);
        c.setSubmittedAt(now);
        if (!c.isFilesChanged() || c.getPreparedAt() == null) c.setPreparedAt(now);

        if (CorrectionRules.needsCheck(step, role)) {
            c.setStatus(TenderCorrection.CHECKING);
            correctionRepository.save(c);
            refreshTenderMark(t);
            log(username, role, "Sent Correction for Check", tenderId, step.getLabel() + ": " + logChanges(step, c));
        } else {
            finish(t, c, step, values, "Finished Correction", username, role);
        }
        return c;
    }

    /**
     * The checker's decision. details: for a technical specification the clearance ("ALL COMPLY" or "COMPLY
     * WITH DEVIATIONS"), for a price from the TPC team optionally the new final price.
     */
    @Transactional
    public TenderCorrection review(String tenderId, Long correctionId, boolean approve, String comment,
                                   Map<String, Object> details, String role, String username) {
        Tender t = lockTender(tenderId);
        TenderCorrection c = active(tenderId, correctionId);
        CorrectionStep step = step(c);
        if (!CorrectionRules.mayCheck(t, step, role, username)) {
            throw new CorrectionException(403, "Your login cannot check this correction.");
        }
        if (!TenderCorrection.CHECKING.equals(c.getStatus())) {
            throw new CorrectionException(409, "This correction is not waiting for a check.");
        }
        String text = clean(comment, MAX_TEXT);
        if (!approve && text.isEmpty()) throw new CorrectionException(400, "Please write what is still wrong.");

        c.setReviewedBy(username);
        c.setReviewedRole(WorkflowPermissions.canonicalRole(role));
        c.setReviewComment(text.isEmpty() ? null : text);
        c.setReviewedAt(LocalDateTime.now());

        if (!approve) {
            c.setStatus(TenderCorrection.RETURNED);
            correctionRepository.save(c);
            refreshTenderMark(t);
            log(username, role, "Returned Correction", tenderId, step.getLabel() + " sent back to its owner."
                    + (step == CorrectionStep.PRICING ? "" : " Comment: " + text));
            return c;
        }

        Map<String, Object> values = parse(c.getNewValues());
        if (step == CorrectionStep.TECH_SPEC) {
            String type = text(details, "complianceType").toUpperCase(Locale.ROOT).contains("DEVIATION")
                    ? "COMPLY WITH DEVIATIONS" : "ALL COMPLY";
            values.put("complianceType", type);
        } else if (step == CorrectionStep.PRICING && details != null && !text(details, "misFinalPrice").isEmpty()) {
            Double price = price(details, "misFinalPrice", "final price");
            List<String> changes = new ArrayList<>(lines(c.getChanges()));
            change(changes, "Final price", money(t.getMisFinalPrice()), money(price));
            c.setChanges(String.join("\n", changes));
            values.put("misFinalPrice", price);
        }
        c.setNewValues(json(values));
        finish(t, c, step, values, "Approved Correction", username, role);
        return c;
    }

    /** "Still correct": the owner looked at what changed and the step needs no change. */
    @Transactional
    public void confirmStillCorrect(String tenderId, String stepName, List<Long> seenIds, String role, String username) {
        CorrectionStep step = CorrectionStep.of(stepName);
        if (step == null) throw new CorrectionException(400, "Unknown step.");
        Tender t = lockTender(tenderId);
        if (!CorrectionRules.mayCorrect(t, step, role, username)) {
            throw new CorrectionException(403, "Your login cannot confirm this step.");
        }
        List<TenderCorrection> active = correctionRepository.findByTenderIdAndStatusIn(tenderId, ACTIVE);
        if (active.stream().anyMatch(c -> step.name().equals(c.getStep()))) {
            throw new CorrectionException(409, step.getLabel() + " is being corrected now.");
        }
        List<TenderRecheck> open = recheckRepository.findByTenderIdAndStatusOrderByIdAsc(tenderId, TenderRecheck.OPEN);
        if (step == CorrectionStep.SUBMISSION && othersOpen(active, open)) {
            throw new CorrectionException(409, "Finish the other corrections first, then confirm the filing again.");
        }
        requireItsTurn(step, active, open);
        // Only what the user saw: a change made in the meantime still has to be looked at.
        List<TenderRecheck> seen = open.stream()
                .filter(r -> step.name().equals(r.getStep()) && seenIds != null && seenIds.contains(r.getId())).toList();
        if (seen.isEmpty()) throw new CorrectionException(409, "There is nothing to confirm any more. Please look at the step again.");
        answer(seen, TenderRecheck.STILL_CORRECT, role, username, LocalDateTime.now());
        refreshTenderMark(t);
        log(username, role, "Confirmed Step Still Correct", tenderId, step == CorrectionStep.SUBMISSION
                ? "The bid on the portal was revised and its filing confirmed again." : step.getLabel() + " checked again: still correct.");
    }

    // ── Reopened from step 1 after a corrigendum ─────────────────────────────

    /**
     * Every finished step has to be checked again; nothing that was entered is cleared. Steps that are not
     * finished go on as usual. The caller has locked the tender. Returns the steps to check.
     */
    @Transactional
    public List<CorrectionStep> checkAllAgain(Tender t, Long corrigendumId) {
        LocalDateTime now = LocalDateTime.now();
        List<CorrectionStep> steps = Arrays.stream(CorrectionStep.values())
                .filter(step -> step != CorrectionStep.OUTCOME && CorrectionRules.isFinished(t, step)).toList();
        for (CorrectionStep step : steps) {
            recheckRepository.save(TenderRecheck.forCorrigendum(t.getId(), step.name(), corrigendumId, now));
        }
        refreshTenderMark(t);
        return steps;
    }

    /** The steps checked again because of a corrigendum, by the ID its recheck points to. */
    public Map<Long, List<TenderRecheck>> checksAfterCorrigenda(String tenderId) {
        return recheckRepository.findByTenderIdOrderByIdAsc(tenderId).stream().filter(r -> r.getCorrigendumId() != null)
                .collect(Collectors.groupingBy(TenderRecheck::getCorrigendumId));
    }

    /**
     * After a reopen from step 1 the steps are checked in order (pricing and document check together). The
     * earlier step this one still waits for, or null when it is its turn.
     */
    private static CorrectionStep waitsFor(CorrectionStep step, List<TenderCorrection> active, List<TenderRecheck> open) {
        if (open.stream().noneMatch(r -> step.name().equals(r.getStep()) && r.getCorrigendumId() != null)) return null;
        return java.util.stream.Stream.concat(active.stream().map(TenderCorrection::getStep), open.stream().map(TenderRecheck::getStep))
                .map(CorrectionStep::of).filter(s -> s != null && s.getCircle() < step.getCircle())
                .min(Comparator.naturalOrder()).orElse(null);
    }

    private static void requireItsTurn(CorrectionStep step, List<TenderCorrection> active, List<TenderRecheck> open) {
        CorrectionStep earlier = waitsFor(step, active, open);
        if (earlier != null) {
            throw new CorrectionException(409, "The tender was reopened from step 1. " + earlier.getLabel() + " has to be finished first.");
        }
    }

    // ── Files ────────────────────────────────────────────────────────────────

    /** A new document version was generated while the step is reopened. */
    @Transactional
    public boolean recordNewVersion(String tenderId, CorrectionStep step, int version) {
        Optional<TenderCorrection> open = withOwner(tenderId, step);
        if (open.isEmpty()) return false;
        TenderCorrection c = open.get();
        Map<String, Object> values = parse(c.getNewValues());
        values.put("version", version);
        c.setNewValues(json(values));
        c.setFilesChanged(true);
        c.setPreparedAt(LocalDateTime.now());
        correctionRepository.save(c);
        return true;
    }

    /** A new EMD receipt, kept with the correction until MIS Team approved it. */
    @Transactional
    public void attachReceipt(String tenderId, Long correctionId, String path, String role, String username) {
        Tender t = lockTender(tenderId);
        TenderCorrection c = active(tenderId, correctionId);
        if (step(c) != CorrectionStep.EMD || !c.isWithOwner() || !CorrectionRules.mayCorrect(t, CorrectionStep.EMD, role, username)) {
            throw new CorrectionException(403, "A receipt can be added only while you correct the EMD payment.");
        }
        Map<String, Object> values = parse(c.getNewValues());
        values.put("emdReceiptDocPath", path);
        c.setNewValues(json(values));
        correctionRepository.save(c);
    }

    /** The Clearance Team put its own three specification files in place of the generated ones. */
    @Transactional
    public void recordClearanceFiles(String tenderId, Long correctionId) {
        TenderCorrection c = active(tenderId, correctionId);
        Map<String, Object> values = parse(c.getNewValues());
        values.put("clearanceFiles", true);
        List<String> changes = new ArrayList<>(lines(c.getChanges()));
        String line = "The Clearance Team uploaded its own specification files";
        if (!changes.contains(line)) changes.add(line);
        c.setNewValues(json(values));
        c.setChanges(String.join("\n", changes));
        correctionRepository.save(c);
    }

    /** Refuses a step's document upload unless this caller is at that point of this correction. */
    @Transactional(readOnly = true)
    public void requireChecker(String tenderId, Long correctionId, CorrectionStep step, String role, String username) {
        Tender t = tenderRepository.findById(tenderId).orElseThrow(() -> new CorrectionException(404, "Tender not found."));
        TenderCorrection c = active(tenderId, correctionId);
        if (step(c) != step || !TenderCorrection.CHECKING.equals(c.getStatus())
                || !CorrectionRules.mayCheck(t, step, role, username)) {
            throw new CorrectionException(403, "Files can be replaced only while you check this correction.");
        }
    }

    @Transactional
    public void deleteFor(String tenderId) {
        recheckRepository.deleteByTenderId(tenderId);
        correctionRepository.deleteByTenderId(tenderId);
    }

    // ── Finishing a correction ───────────────────────────────────────────────

    private void finish(Tender t, TenderCorrection c, CorrectionStep step, Map<String, Object> values,
                        String action, String username, String role) {
        LocalDateTime now = LocalDateTime.now();
        CorrectionRules.Effect effect = apply(t, c, step, values, username);
        tenderRepository.save(t);
        c.setStatus(TenderCorrection.DONE);
        close(c, username);

        // What this step itself had to check again is answered, as far as it was known when the values were prepared.
        List<TenderRecheck> open = recheckRepository.findByTenderIdAndStatusOrderByIdAsc(t.getId(), TenderRecheck.OPEN);
        answer(open.stream().filter(r -> step.name().equals(r.getStep())
                && !r.getCreatedAt().isAfter(c.getPreparedAt())).toList(), TenderRecheck.UPDATED, role, username, now);

        for (CorrectionStep affected : CorrectionRules.affected(t, step, effect)) {
            recheckRepository.save(new TenderRecheck(t.getId(), affected.name(), c.getId(), now));
        }
        refreshTenderMark(t);
        log(username, role, action, t.getId(), step.getLabel() + ": " + logChanges(step, c));
    }

    /** Writes the corrected values to the tender. Its stage and step statuses stay as they are. */
    private CorrectionRules.Effect apply(Tender t, TenderCorrection c, CorrectionStep step, Map<String, Object> v, String username) {
        String nowIso = LocalDateTime.now().format(java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        TenderWorkflowState state = workflowStateRepository.findByTenderId(t.getId()).orElse(null);
        boolean quantities = false, products = false, emdApplicability = false;
        switch (step) {
            case ASSIGNMENT -> {
                String executive = text(v, "misExecutive");
                if (!executive.equalsIgnoreCase(Objects.toString(t.getMisExecutive(), "").trim())) {
                    t.setMisExecutive(executive);
                    t.setAssignedBy(username);
                    t.setAssignedAt(nowIso);
                    if (state != null) { state.setAssignedExecutive(executive); state.setAssignedAt(nowIso); }
                }
                Integer quoted = (Integer) v.get("quotedQty");
                quantities = !Objects.equals(quoted, t.getQuotedQty());
                t.setQuotedQty(quoted);
                List<Line> before = productService.linesOrDefault(t);
                List<Line> after = toLines(v.get("products"));
                products = !names(before).equals(names(after));
                boolean linesChanged = products || !quantitiesByName(before).equals(quantitiesByName(after));
                if (linesChanged) {
                    quantities = true;
                    if (!products && after.size() == 1 && productService.saved(t.getId()).isEmpty()) {
                        t.setBidQty(after.get(0).quantity());
                    } else {
                        productService.replace(t, toMaps(after), username);
                    }
                }
                redoUnfinishedWork(t, state, c, linesChanged, quantities, username);
            }
            case TECH_SPEC -> {
                t.setFinalTechSpecFilename("Combined_Technical_Data_Sheet.pdf");
                t.setSpecComplianceType(text(v, "complianceType"));
                if (Boolean.TRUE.equals(v.get("clearanceFiles"))) {
                    t.setFinalTechSpecUploadedBy(username);
                    t.setFinalTechSpecUploadedAt(nowIso);
                }
                if (state != null) {
                    state.setFinalTechSpecFilename(t.getFinalTechSpecFilename());
                    state.setSpecComplianceType(t.getSpecComplianceType());
                    state.setSpecClearanceRemarks(c.getReviewComment());
                }
            }
            case BID_DOCS -> { if (state != null) state.setBidPackageGeneratedAt(nowIso); }
            case EMD -> {
                boolean applicable = Boolean.TRUE.equals(v.get("emdApplicable"));
                emdApplicability = applicable == CorrectionRules.isEmdExempt(t);
                t.setEmdApplicable(applicable);
                t.setPaymentStatus("Approved");
                if (applicable) {
                    // An EMD of 0 in the tender's details means exempt on every page.
                    if (t.getEmd() != null && t.getEmd() == 0.0) t.setEmd(number(v.get("emdAmountActual")));
                    t.setEmdAmountActual(number(v.get("emdAmountActual")));
                    t.setEmdPaymentMode(textOrNull(v, "emdPaymentMode"));
                    t.setEmdPaymentRef(textOrNull(v, "emdPaymentRef"));
                    t.setEmdPaymentDate(textOrNull(v, "emdPaymentDate"));
                    if (!text(v, "emdReceiptDocPath").isEmpty()) {
                        t.setEmdReceiptDocPath(text(v, "emdReceiptDocPath"));
                        t.setEmdReceiptConfidential(true);
                    }
                }
                if (state != null) {
                    state.setEmdApplicable(applicable);
                    state.setEmdStatus(applicable ? "APPROVED" : "EXEMPT_SKIPPED");
                    if (applicable) {
                        state.setEmdAmount(t.getEmdAmountActual());
                        state.setEmdPaymentMode(t.getEmdPaymentMode());
                        state.setEmdReceiptDocPath(t.getEmdReceiptDocPath());
                        state.setEmdApprovedBy(username);
                        state.setEmdApprovedAt(nowIso);
                    }
                }
            }
            case PRICING -> {
                if (v.get("tpcPurchasePrice") != null) {
                    t.setTpcPurchasePrice(number(v.get("tpcPurchasePrice")));
                    if (state != null) state.setTpcPurchasePrice(t.getTpcPurchasePrice());
                }
                if (v.get("misFinalPrice") != null) t.setMisFinalPrice(number(v.get("misFinalPrice")));
                t.setPricingGoAheadBy(username);
                t.setPricingGoAheadAt(nowIso);
                if (state != null) {
                    state.setMisFinalPrice(t.getMisFinalPrice());
                    state.setPricingGoAheadBy(username);
                    state.setPricingGoAheadAt(nowIso);
                }
            }
            case DOC_CHECK -> {
                if (state != null) {
                    state.setDocsVerifiedBy(username);
                    state.setDocsVerifiedAt(nowIso);
                    state.setDocVerificationRemarks(text(v, "remarks"));
                }
            }
            case SUBMISSION -> { }
            case OUTCOME -> {
                boolean won = "Won".equals(text(v, "outcome"));
                String before = t.getStatus();
                t.setStatus(won ? "Awarded" : "Not Awarded");
                t.setOutcomeStatus(won ? "Won" : "Lost");
                t.setCurrentStage(won ? "WON" : "LOST");
                t.setLossReason(won ? null : text(v, "lossReason"));
                if (state != null) {
                    state.setOutcomeStatus(t.getOutcomeStatus());
                    state.setLossReason(t.getLossReason());
                    state.setStepName(won ? "OUTCOME_WON" : "OUTCOME_LOST");
                }
                if (!t.getStatus().equalsIgnoreCase(Objects.toString(before, ""))) {
                    statusHistoryRepository.save(new StatusHistory(t.getId(), before, t.getStatus(), username, stamp()));
                }
            }
        }
        if (state != null) workflowStateRepository.save(state);
        return new CorrectionRules.Effect(quantities, products, emdApplicability);
    }

    /**
     * Finished steps are checked again. Work that is only half done with the old product or quantity goes back to
     * the team that did it: a specification not cleared yet, and a TPC price without a final price.
     */
    private void redoUnfinishedWork(Tender t, TenderWorkflowState state, TenderCorrection c, boolean linesChanged,
                                    boolean quantities, String username) {
        List<String> notes = new ArrayList<>(lines(c.getChanges()));
        if (linesChanged && !CorrectionRules.isFinished(t, CorrectionStep.TECH_SPEC)
                && List.of("Generated", "Pending", "Rejected").contains(Objects.toString(t.getSpecVerificationStatus(), ""))) {
            t.setSpecVerificationStatus(null);
            if (state != null) state.setSpecStatus("DRAFT");
            deletePendingRequests(t.getId(), TenderWorkflowStage.SPEC_CLEARANCE);
            notes.add("The technical specification has to be generated again");
        }
        if (quantities && !CorrectionRules.isFinished(t, CorrectionStep.PRICING)
                && CorrectionRules.positive(t.getTpcPurchasePrice()) && !CorrectionRules.eq(t.getPricingRoute(), "MIS")) {
            t.setTpcPurchasePrice(null);
            t.setPricingRoute("TPC");
            if (CorrectionRules.eq(t.getCurrentStage(), "MIS_PRICING")) t.setCurrentStage("TPC_PRICING");
            if (state != null) {
                state.setTpcPurchasePrice(null);
                state.setPricingRoute("TPC");
                state.setTrackAPricingStatus("TPC_PENDING");
            }
            deletePendingRequests(t.getId(), TenderWorkflowStage.MIS_PRICING);
            deletePendingRequests(t.getId(), TenderWorkflowStage.TPC_PRICING);
            approvalRepository.save(new TenderApprovalRequest(t.getId(), TenderWorkflowStage.TPC_PRICING, username, "TPC Team", "PENDING"));
            notes.add("The TPC Team has to give its price again");
        }
        c.setChanges(String.join("\n", notes));
    }

    private void deletePendingRequests(String tenderId, TenderWorkflowStage stage) {
        approvalRepository.findByTenderIdAndStageOrderByCreatedAtDesc(tenderId, stage).stream()
                .filter(r -> "PENDING".equalsIgnoreCase(r.getStatus())).forEach(approvalRepository::delete);
    }

    // ── The corrected values of each step ────────────────────────────────────

    private Map<String, Object> assignmentValues(Tender t, Map<String, Object> body, List<String> changes) {
        String executive = text(body, "misExecutive");
        if (executive.isEmpty()) throw new CorrectionException(400, "Select the executive.");
        String oldExecutive = Objects.toString(t.getMisExecutive(), "").trim();
        if (!executive.equalsIgnoreCase(oldExecutive)) {
            boolean known = userRepository.findById(executive)
                    .map(u -> "Tender Executive".equals(WorkflowPermissions.canonicalRole(u.getRole()))).orElse(false);
            if (!known) throw new CorrectionException(400, "\"" + executive + "\" is not a Tender Executive.");
        }

        List<Line> before = productService.linesOrDefault(t);
        List<Line> after;
        try {
            after = TenderProductService.validate(rawProducts(body.get("products")));
        } catch (IllegalArgumentException e) {
            throw new CorrectionException(400, e.getMessage());
        }
        if (after.size() == 1 && after.get(0).quantity() == null && before.get(0).quantity() != null) {
            throw new CorrectionException(400, "Enter the quantity.");
        }
        // Model numbers are the executive's: a product that stays keeps the one it has.
        Map<String, String> models = new HashMap<>();
        before.forEach(l -> models.put(l.name().toLowerCase(Locale.ROOT), l.model()));
        after = after.stream().map(l -> new Line(l.name(), l.quantity(), models.getOrDefault(l.name().toLowerCase(Locale.ROOT), ""))).toList();
        Integer quoted = quantity(body, "quotedQty", "quoted quantity");

        change(changes, "Executive", oldExecutive, executive.equalsIgnoreCase(oldExecutive) ? oldExecutive : executive);
        productChanges(before, after, changes);
        change(changes, "Quoted quantity", Objects.toString(t.getQuotedQty(), ""), Objects.toString(quoted, ""));

        Map<String, Object> values = new LinkedHashMap<>();
        values.put("misExecutive", executive);
        values.put("quotedQty", quoted);
        values.put("products", toMaps(after));
        return values;
    }

    static void productChanges(List<Line> before, List<Line> after, List<String> changes) {
        if (before.size() == 1 && after.size() == 1) {
            change(changes, "Product", before.get(0).name(), after.get(0).name());
            change(changes, "Quantity", before.get(0).quantityText(), after.get(0).quantityText());
            return;
        }
        Map<String, Line> old = new LinkedHashMap<>();
        before.forEach(l -> old.put(l.name().toLowerCase(Locale.ROOT), l));
        for (Line l : after) {
            Line was = old.remove(l.name().toLowerCase(Locale.ROOT));
            if (was == null) changes.add("Product added: " + l.name() + " (quantity " + l.quantityText() + ")");
            else change(changes, "Quantity of " + l.name(), was.quantityText(), l.quantityText());
        }
        old.values().forEach(l -> changes.add("Product removed: " + l.name()));
    }

    private Map<String, Object> documentValues(Tender t, CorrectionStep step, TenderCorrection c, List<String> changes) {
        if (!c.isFilesChanged()) {
            throw new CorrectionException(409, step == CorrectionStep.TECH_SPEC
                    ? "Generate the technical specification again first, then send it to the Clearance Team."
                    : "Generate the bid documents again first, then finish the correction.");
        }
        Map<String, Object> values = parse(c.getNewValues());
        // A document sent again after it was returned starts from its own changes, not from the earlier check's.
        values.remove("clearanceFiles");
        changes.add((step == CorrectionStep.TECH_SPEC ? "Technical specification" : "Bid documents")
                + " generated again (version " + values.get("version") + ")");
        Map<String, Line> old = new HashMap<>();
        toLines(parse(c.getOldValues()).get("products")).forEach(l -> old.put(l.name().toLowerCase(Locale.ROOT), l));
        for (Line l : productService.linesOrDefault(t)) {
            Line was = old.get(l.name().toLowerCase(Locale.ROOT));
            change(changes, "Model number of " + l.name(), was == null ? "" : was.model(), l.model());
        }
        return values;
    }

    private Map<String, Object> emdValues(Tender t, TenderCorrection c, Map<String, Object> body, List<String> changes) {
        boolean applicable = Boolean.parseBoolean(text(body, "emdApplicable"));
        boolean wasApplicable = !CorrectionRules.isEmdExempt(t);
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("emdApplicable", applicable);
        if (applicable != wasApplicable) {
            changes.add(applicable ? "EMD changed from not required to required" : "EMD changed from required to not required");
        }
        if (!applicable) return values;

        Double amount = price(body, "emdAmountActual", "EMD amount");
        String mode = field(body, "emdPaymentMode", "payment mode");
        if (mode.isEmpty()) throw new CorrectionException(400, "Select the payment mode.");
        String ref = field(body, "emdPaymentRef", "payment reference");
        String date = text(body, "emdPaymentDate");
        if (!date.isEmpty() && !date.equals(Objects.toString(t.getEmdPaymentDate(), ""))) {
            try {
                LocalDate.parse(date);
            } catch (DateTimeParseException e) {
                throw new CorrectionException(400, "Enter a valid payment date.");
            }
        }
        String receipt = text(parse(c.getNewValues()), "emdReceiptDocPath");
        change(changes, "EMD amount", money(t.getEmdAmountActual()), money(amount));
        change(changes, "Payment mode", t.getEmdPaymentMode(), mode);
        change(changes, "Payment reference", t.getEmdPaymentRef(), ref);
        change(changes, "Payment date", t.getEmdPaymentDate(), date);
        if (!receipt.isEmpty() && !receipt.equals(t.getEmdReceiptDocPath())) changes.add("New payment receipt attached");
        values.put("emdAmountActual", amount);
        values.put("emdPaymentMode", mode);
        values.put("emdPaymentRef", ref);
        values.put("emdPaymentDate", date);
        if (!receipt.isEmpty()) values.put("emdReceiptDocPath", receipt);
        return values;
    }

    private Map<String, Object> pricingValues(Tender t, Map<String, Object> body, String role, List<String> changes) {
        Map<String, Object> values = new LinkedHashMap<>();
        if (!text(body, "tpcPurchasePrice").isEmpty()) {
            Double tpc = price(body, "tpcPurchasePrice", "manufacturer purchase price");
            change(changes, "Manufacturer purchase price", money(t.getTpcPurchasePrice()), money(tpc));
            values.put("tpcPurchasePrice", tpc);
        }
        if (WorkflowPermissions.allowed(role, WorkflowPermissions.Action.SET_MIS_PRICE) && !text(body, "misFinalPrice").isEmpty()) {
            Double fin = price(body, "misFinalPrice", "final price");
            change(changes, "Final price", money(t.getMisFinalPrice()), money(fin));
            values.put("misFinalPrice", fin);
        }
        if (values.isEmpty()) throw new CorrectionException(400, "Enter the corrected price.");
        return values;
    }

    private Map<String, Object> confirmationValues(CorrectionStep step, Map<String, Object> body, List<String> changes) {
        String remarks = clean(text(body, "remarks"), MAX_TEXT);
        if (remarks.isEmpty()) throw new CorrectionException(400, "Please write what you checked.");
        changes.add((step == CorrectionStep.DOC_CHECK ? "Documents checked again: " : "Filing confirmed again: ") + remarks.replace('\n', ' '));
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("remarks", remarks);
        return values;
    }

    private Map<String, Object> outcomeValues(Tender t, Map<String, Object> body, List<String> changes) {
        String outcome = text(body, "outcome");
        if (!List.of("Won", "Lost").contains(outcome)) throw new CorrectionException(400, "Select Won or Lost.");
        String reason = clean(text(body, "lossReason"), MAX_FIELD);
        if ("Lost".equals(outcome) && reason.isEmpty()) throw new CorrectionException(400, "Please write the reason for the loss.");
        change(changes, "Outcome", outcomeOf(t), outcome);
        if ("Lost".equals(outcome)) change(changes, "Reason for loss", t.getLossReason(), reason);
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("outcome", outcome);
        values.put("lossReason", "Lost".equals(outcome) ? reason : "");
        return values;
    }

    private static String outcomeOf(Tender t) {
        return CorrectionRules.eq(t.getOutcomeStatus(), "Won") || CorrectionRules.eq(t.getCurrentStage(), "WON")
                || CorrectionRules.eq(t.getStatus(), "Won") || CorrectionRules.eq(t.getStatus(), "Awarded") ? "Won" : "Lost";
    }

    /** The step's present values, as kept with the correction and shown in its form. */
    private Map<String, Object> currentValues(Tender t, CorrectionStep step) {
        Map<String, Object> v = new LinkedHashMap<>();
        switch (step) {
            case ASSIGNMENT -> {
                v.put("misExecutive", t.getMisExecutive());
                v.put("quotedQty", t.getQuotedQty());
                v.put("products", toMaps(productService.linesOrDefault(t)));
            }
            case TECH_SPEC, BID_DOCS -> v.put("products", toMaps(productService.linesOrDefault(t)));
            case EMD -> {
                v.put("emdApplicable", !CorrectionRules.isEmdExempt(t));
                v.put("emdAmountActual", t.getEmdAmountActual());
                v.put("emdPaymentMode", t.getEmdPaymentMode());
                v.put("emdPaymentRef", t.getEmdPaymentRef());
                v.put("emdPaymentDate", t.getEmdPaymentDate());
                v.put("emdReceiptDocPath", t.getEmdReceiptDocPath());
            }
            case PRICING -> {
                v.put("tpcPurchasePrice", t.getTpcPurchasePrice());
                v.put("misFinalPrice", t.getMisFinalPrice());
            }
            case OUTCOME -> {
                v.put("outcome", outcomeOf(t));
                v.put("lossReason", t.getLossReason());
            }
            default -> { }
        }
        return v;
    }

    /** What the form starts with: the values on the tender, and over them the ones sent before. */
    private Map<String, Object> formValues(Tender t, CorrectionStep step, TenderCorrection c, String role) {
        Map<String, Object> values = currentValues(t, step);
        values.putAll(parse(c.getNewValues()));
        if (!WorkflowPermissions.allowed(role, WorkflowPermissions.Action.VIEW_TPC_PRICE)) values.remove("tpcPurchasePrice");
        // The form of the TPC team has only its own price; MIS Team sets the final one.
        if (step == CorrectionStep.PRICING) {
            values.put("tpcCorrects", !WorkflowPermissions.allowed(role, WorkflowPermissions.Action.SET_MIS_PRICE));
        }
        return values;
    }

    // ── What the pages are told ──────────────────────────────────────────────

    /** Prices stay with the teams that may see them: everyone else reads only "Price was corrected". */
    private static Map<String, Object> describe(TenderCorrection c, List<TenderRecheck> rechecks, String role) {
        CorrectionStep step = step(c);
        boolean hidden = step == CorrectionStep.PRICING
                && !WorkflowPermissions.allowed(role, WorkflowPermissions.Action.VIEW_TPC_PRICE);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("step", c.getStep());
        m.put("label", step.getLabel());
        m.put("status", c.getStatus());
        m.put("reason", hidden ? null : c.getReason());
        m.put("reopenedBy", c.getReopenedBy());
        m.put("reopenedRole", c.getReopenedRole());
        m.put("reopenedAt", iso(c.getReopenedAt()));
        m.put("afterFiling", c.isAfterFiling());
        m.put("filesChanged", c.isFilesChanged());
        m.put("changes", c.getChanges() == null ? List.of() : hidden ? List.of("Price was corrected") : lines(c.getChanges()));
        m.put("submittedBy", c.getSubmittedBy());
        m.put("submittedAt", iso(c.getSubmittedAt()));
        m.put("reviewedBy", c.getReviewedBy());
        m.put("reviewedRole", c.getReviewedRole());
        m.put("reviewComment", hidden ? null : c.getReviewComment());
        m.put("reviewedAt", iso(c.getReviewedAt()));
        m.put("closedBy", c.getClosedBy());
        m.put("closedAt", iso(c.getClosedAt()));
        m.put("rechecks", rechecks.stream().map(r -> {
            Map<String, Object> x = new LinkedHashMap<>();
            CorrectionStep s = CorrectionStep.of(r.getStep());
            x.put("label", s == null ? r.getStep() : s.getLabel());
            x.put("status", r.getStatus());
            x.put("closedBy", r.getClosedBy());
            x.put("closedAt", iso(r.getClosedAt()));
            return x;
        }).toList());
        return m;
    }

    private static String checkerName(CorrectionStep step) {
        return switch (step) {
            case TECH_SPEC -> "Clearance Team";
            case EMD, PRICING -> "MIS Team";
            default -> null;
        };
    }

    private static String stateOf(TenderCorrection active, boolean recheck, boolean waits) {
        if (active != null) return TenderCorrection.CHECKING.equals(active.getStatus()) ? "CHECKING" : "CORRECTING";
        return recheck ? (waits ? "QUEUED" : "RECHECK") : null;
    }

    private static boolean othersOpen(List<TenderCorrection> active, List<TenderRecheck> openRechecks) {
        return !active.isEmpty() || openRechecks.stream().anyMatch(r -> !CorrectionStep.SUBMISSION.name().equals(r.getStep()));
    }

    // ── Storage helpers ──────────────────────────────────────────────────────

    /**
     * Keeps tenders.correction_steps ("EMD:CORRECTING,PRICING:RECHECK") for the circles of every page and the
     * daily mail. The column is written only here: an ordinary save of a tender leaves it alone.
     */
    private void refreshTenderMark(Tender t) {
        List<TenderCorrection> active = correctionRepository.findByTenderIdAndStatusIn(t.getId(), ACTIVE);
        List<TenderRecheck> open = recheckRepository.findByTenderIdAndStatusOrderByIdAsc(t.getId(), TenderRecheck.OPEN);
        Set<String> rechecks = open.stream().map(TenderRecheck::getStep).collect(Collectors.toSet());
        List<String> marks = new ArrayList<>();
        for (CorrectionStep step : CorrectionStep.values()) {
            TenderCorrection c = active.stream().filter(x -> step.name().equals(x.getStep())).findFirst().orElse(null);
            String state = stateOf(c, rechecks.contains(step.name()), waitsFor(step, active, open) != null);
            if (state != null) marks.add(step.name() + ":" + state);
        }
        String mark = marks.isEmpty() ? null : String.join(",", marks);
        entityManager.flush();
        if (mark == null) {
            entityManager.createNativeQuery("UPDATE tenders SET correction_steps = NULL WHERE id = :id")
                    .setParameter("id", t.getId()).executeUpdate();
        } else {
            entityManager.createNativeQuery("UPDATE tenders SET correction_steps = :mark WHERE id = :id")
                    .setParameter("mark", mark).setParameter("id", t.getId()).executeUpdate();
        }
        t.setCorrectionSteps(mark);
        DataVersion.tenderChangedAfterCommit(t.getId());
    }

    private void answer(List<TenderRecheck> rechecks, String how, String role, String username, LocalDateTime now) {
        for (TenderRecheck r : rechecks) {
            r.setStatus(how);
            r.setClosedBy(username);
            r.setClosedRole(WorkflowPermissions.canonicalRole(role));
            r.setClosedAt(now);
            recheckRepository.save(r);
        }
    }

    private void close(TenderCorrection c, String username) {
        c.setClosedBy(username);
        c.setClosedAt(LocalDateTime.now());
        correctionRepository.save(c);
    }

    /** Every change locks the tender row first, so two people never change its corrections at the same moment. */
    private Tender lockTender(String tenderId) {
        Tender t = tenderId == null ? null : entityManager.find(Tender.class, tenderId, LockModeType.PESSIMISTIC_WRITE);
        if (t == null) throw new CorrectionException(404, "Tender not found.");
        if (TenderCancelService.isSkipped(t)) throw new CorrectionException(409, "This tender is skipped.");
        return t;
    }

    private TenderCorrection active(String tenderId, Long correctionId) {
        TenderCorrection c = correctionId == null ? null : correctionRepository.findById(correctionId).orElse(null);
        if (c == null || !c.getTenderId().equals(tenderId)) throw new CorrectionException(404, "Correction not found.");
        if (!c.isActive()) throw new CorrectionException(409, "This correction is already finished.");
        return c;
    }

    private static CorrectionStep step(TenderCorrection c) {
        CorrectionStep step = CorrectionStep.of(c.getStep());
        if (step == null) throw new CorrectionException(500, "Unknown step " + c.getStep() + ".");
        return step;
    }

    /** The activity log is read by every team, so it never names a price, and keeps at most 255 characters. */
    private static String logChanges(CorrectionStep step, TenderCorrection c) {
        return step == CorrectionStep.PRICING ? "price was corrected." : String.join("; ", lines(c.getChanges())) + ".";
    }

    private void log(String username, String role, String action, String tenderId, String details) {
        String text = details.length() > 255 ? details.substring(0, 252) + "..." : details;
        activityLogRepository.save(new ActivityLog(username, WorkflowPermissions.canonicalRole(role), action, tenderId, stamp(), text));
    }

    private static String stamp() { return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()); }

    // ── Value helpers ────────────────────────────────────────────────────────

    static void change(List<String> changes, String label, String before, String after) {
        String a = Objects.toString(before, "").trim(), b = Objects.toString(after, "").trim();
        if (a.equals(b)) return;
        if (a.isEmpty()) changes.add(label + " entered: " + b);
        else if (b.isEmpty()) changes.add(label + " removed (was " + a + ")");
        else changes.add(label + " changed from " + a + " to " + b);
    }

    private static String text(Map<String, Object> map, String key) {
        return map == null ? "" : Objects.toString(map.get(key), "").trim();
    }

    private static String textOrNull(Map<String, Object> map, String key) {
        String s = text(map, key);
        return s.isEmpty() ? null : s;
    }

    private static String field(Map<String, Object> body, String key, String name) {
        String s = text(body, key);
        if (s.length() > MAX_FIELD) throw new CorrectionException(400, "The " + name + " is too long.");
        return s;
    }

    private static Double price(Map<String, Object> body, String key, String name) {
        try {
            double value = Double.parseDouble(text(body, key));
            if (Double.isFinite(value) && value > 0) return value;
        } catch (NumberFormatException ignored) {
            // answered below
        }
        throw new CorrectionException(400, "Enter a valid " + name + ".");
    }

    private static Integer quantity(Map<String, Object> body, String key, String name) {
        String s = text(body, key);
        if (s.isEmpty()) return null;
        try {
            int value = new BigDecimal(s).intValueExact();
            if (value >= 1 && value <= TenderProductService.MAX_QUANTITY) return value;
        } catch (ArithmeticException | NumberFormatException ignored) {
            // answered below
        }
        throw new CorrectionException(400, "Enter a valid " + name + ".");
    }

    private static Double number(Object value) { return value instanceof Number n ? n.doubleValue() : null; }

    private static String money(Double value) {
        return value == null ? "" : "₹" + BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private static String clean(String text, int max) {
        if (text == null) return "";
        String s = text.trim();
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static List<Map<String, Object>> rawProducts(Object raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                Map<String, Object> product = new LinkedHashMap<>();
                if (item instanceof Map<?, ?> map) map.forEach((k, v) -> product.put(String.valueOf(k), v));
                out.add(product);
            }
        }
        return out;
    }

    private static List<Line> toLines(Object raw) {
        return rawProducts(raw).stream().map(p -> new Line(text(p, "name"),
                p.get("quantity") instanceof Number n ? n.intValue() : null, text(p, "modelNumber"))).toList();
    }

    private static List<Map<String, Object>> toMaps(List<Line> lines) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Line l : lines) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", l.name());
            m.put("quantity", l.quantity());
            m.put("modelNumber", l.model());
            out.add(m);
        }
        return out;
    }

    private static Set<String> names(List<Line> lines) {
        return lines.stream().map(l -> l.name().toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
    }

    private static Map<String, String> quantitiesByName(List<Line> lines) {
        Map<String, String> out = new HashMap<>();
        lines.forEach(l -> out.put(l.name().toLowerCase(Locale.ROOT), l.quantityText()));
        return out;
    }

    private static List<String> lines(String text) {
        return text == null || text.isBlank() ? List.of() : List.of(text.split("\n"));
    }

    private static int order(String stepName) {
        CorrectionStep step = CorrectionStep.of(stepName);
        return step == null ? Integer.MAX_VALUE : step.ordinal();
    }

    private static String labels(Collection<String> stepNames) {
        return stepNames.stream().map(CorrectionStep::of).filter(Objects::nonNull).map(CorrectionStep::getLabel)
                .collect(Collectors.joining(", "));
    }

    private static String iso(LocalDateTime time) {
        return time == null ? null : time.atZone(ZoneId.systemDefault()).toInstant().toString();
    }

    private static String json(Map<String, Object> values) {
        try {
            return JSON.writeValueAsString(values);
        } catch (Exception e) {
            throw new IllegalStateException("Could not save the corrected values", e);
        }
    }

    private static Map<String, Object> parse(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        try {
            return JSON.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            throw new IllegalStateException("Could not read the corrected values", e);
        }
    }
}
