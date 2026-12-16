package com.tenderpocket.services;

import com.tenderpocket.config.WorkflowPermissions;
import com.tenderpocket.models.ActivityLog;
import com.tenderpocket.models.StatusHistory;
import com.tenderpocket.models.Tender;
import com.tenderpocket.models.TenderApprovalRequest;
import com.tenderpocket.models.TenderCancelRequest;
import com.tenderpocket.repositories.ActivityLogRepository;
import com.tenderpocket.repositories.StatusHistoryRepository;
import com.tenderpocket.repositories.TenderApprovalRepository;
import com.tenderpocket.repositories.TenderCancelRequestRepository;
import com.tenderpocket.repositories.TenderRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.SimpleDateFormat;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Cancelling a tender. Any team asks with a reason; MIS Team or Admin approves (one approval is enough) or
 * rejects. When MIS Team or Admin cancels a tender themselves it is skipped at once. A skipped tender keeps
 * all its data and gets the status "Skipped"; only Admin can bring it back.
 */
@Service
public class TenderCancelService {

    public static final String SKIPPED = "Skipped";
    private static final int MAX_TEXT = 1000;

    /** Stored statuses after which there is nothing left to cancel. */
    private static final Set<String> FINISHED_STATUSES = Set.of(
            "skipped", "won", "lost", "awarded", "not awarded", "submitted", "filed",
            "not participating", "non_participating", "missed opportunity");
    private static final Set<String> FINISHED_STAGES = Set.of(
            "SUBMITTED", "WIN_LOSS_PENDING", "WON", "LOST", "UNABLE_TO_SUBMIT");

    /** A refused action, with the HTTP status to answer. */
    public static class CancelException extends RuntimeException {
        private final int status;
        public CancelException(int status, String message) {
            super(message);
            this.status = status;
        }
        public int getStatus() { return status; }
    }

    @Autowired private TenderRepository tenderRepository;
    @Autowired private TenderCancelRequestRepository cancelRepository;
    @Autowired private TenderApprovalRepository approvalRepository;
    @Autowired private ActivityLogRepository activityLogRepository;
    @Autowired private StatusHistoryRepository statusHistoryRepository;

    @PersistenceContext
    private EntityManager entityManager;

    public static boolean isSkipped(Tender t) {
        return t != null && SKIPPED.equalsIgnoreCase(t.getStatus());
    }

    public static boolean isApprover(String role) {
        String canonical = WorkflowPermissions.canonicalRole(role);
        return "MIS Team".equals(canonical) || "Admin".equals(canonical);
    }

    /** Why this tender cannot be cancelled now, or null when it can. */
    public static String whyNotCancellable(Tender t) {
        if (t == null) return "Tender not found.";
        if (isSkipped(t)) return "This tender is already skipped.";
        String status = t.getStatus() == null ? "" : t.getStatus().trim().toLowerCase(Locale.ROOT);
        String stage = t.getCurrentStage() == null ? "" : t.getCurrentStage().trim().toUpperCase(Locale.ROOT);
        if (FINISHED_STATUSES.contains(status) || FINISHED_STAGES.contains(stage)
                || "Approved".equalsIgnoreCase(t.getSubmissionStatus())) {
            return "This tender is already submitted or closed, so it can no longer be cancelled.";
        }
        return null;
    }

    /** Whether this user may ask to cancel this tender: executives only for their own tenders. */
    public static boolean mayRequest(Tender t, String role, String username) {
        String canonical = WorkflowPermissions.canonicalRole(role);
        if (canonical.isEmpty()) return false;
        if ("Tender Executive".equals(canonical)) {
            String exec = t.getMisExecutive();
            return exec != null && username != null && exec.trim().equalsIgnoreCase(username.trim());
        }
        return true;
    }

    @Transactional
    public TenderCancelRequest request(String tenderId, String reason, String role, String username) {
        String text = clean(reason);
        if (text.isEmpty()) throw new CancelException(400, "Please give a reason for cancelling this tender.");
        Tender tender = lockTender(tenderId);
        if (!mayRequest(tender, role, username)) {
            throw new CancelException(403, "Only the executive assigned to this tender can ask to cancel it.");
        }
        String why = whyNotCancellable(tender);
        if (why != null) throw new CancelException(409, why);
        if (cancelRepository.findFirstByTenderIdAndStatusOrderByRequestedAtDesc(tenderId, TenderCancelRequest.PENDING).isPresent()) {
            throw new CancelException(409, "A cancel request for this tender is already waiting for MIS Team or Admin.");
        }

        TenderCancelRequest req = new TenderCancelRequest();
        req.setTenderId(tenderId);
        req.setReason(text);
        req.setRequestedBy(username);
        req.setRequestedRole(WorkflowPermissions.canonicalRole(role));
        req.setRequestedAt(LocalDateTime.now());
        req.setStageAtRequest(tender.getCurrentStage());

        if (isApprover(role)) {
            // MIS Team and Admin approve cancel requests, so their own cancel needs no one else.
            skip(tender, req, role, username, "Cancelled directly by " + WorkflowPermissions.canonicalRole(role) + ".");
            log(username, role, "Skipped Tender", tenderId, "Cancelled the tender; it is now tagged Skipped. Reason: " + text);
        } else {
            req = cancelRepository.save(req);
            log(username, role, "Requested Tender Cancel", tenderId, "Asked MIS Team / Admin to cancel this tender. Reason: " + text);
        }
        return req;
    }

    @Transactional
    public TenderCancelRequest review(Long requestId, boolean approve, String comment, String role, String username) {
        if (!isApprover(role)) throw new CancelException(403, "Only MIS Team or Admin can approve or reject a cancel request.");
        TenderCancelRequest req = entityManager.find(TenderCancelRequest.class, requestId);
        if (req == null) throw new CancelException(404, "Cancel request not found.");
        Tender tender = lockTender(req.getTenderId());
        entityManager.refresh(req, LockModeType.PESSIMISTIC_WRITE);
        if (!TenderCancelRequest.PENDING.equals(req.getStatus())) {
            throw new CancelException(409, "This cancel request was already handled (" + req.getStatus().toLowerCase(Locale.ROOT) + ").");
        }
        String text = clean(comment);
        if (approve) {
            String why = whyNotCancellable(tender);
            if (why != null) throw new CancelException(409, why + " Reject the request instead.");
            skip(tender, req, role, username, text.isEmpty() ? null : text);
            log(username, role, "Approved Tender Cancel", tender.getId(),
                    "Approved the cancel request from " + req.getRequestedBy() + "; the tender is now tagged Skipped."
                            + (text.isEmpty() ? "" : " Comment: " + text));
        } else {
            if (text.isEmpty()) throw new CancelException(400, "Please write why the cancel request is rejected.");
            req.setStatus(TenderCancelRequest.REJECTED);
            req.setReviewedBy(username);
            req.setReviewedRole(WorkflowPermissions.canonicalRole(role));
            req.setReviewComment(text);
            req.setReviewedAt(LocalDateTime.now());
            cancelRepository.save(req);
            log(username, role, "Rejected Tender Cancel", tender.getId(),
                    "Rejected the cancel request from " + req.getRequestedBy() + ". Comment: " + text);
        }
        return req;
    }

    @Transactional
    public TenderCancelRequest withdraw(Long requestId, String role, String username) {
        TenderCancelRequest req = entityManager.find(TenderCancelRequest.class, requestId, LockModeType.PESSIMISTIC_WRITE);
        if (req == null) throw new CancelException(404, "Cancel request not found.");
        if (username == null || !username.equalsIgnoreCase(req.getRequestedBy())) {
            throw new CancelException(403, "Only the person who asked can withdraw this cancel request.");
        }
        if (!TenderCancelRequest.PENDING.equals(req.getStatus())) {
            throw new CancelException(409, "This cancel request was already handled (" + req.getStatus().toLowerCase(Locale.ROOT) + ").");
        }
        req.setStatus(TenderCancelRequest.WITHDRAWN);
        req.setReviewedAt(LocalDateTime.now());
        cancelRepository.save(req);
        log(username, role, "Withdrew Tender Cancel", req.getTenderId(), "Withdrew the request to cancel this tender.");
        return req;
    }

    @Transactional
    public Tender restore(String tenderId, String role, String username) {
        if (!"Admin".equals(WorkflowPermissions.canonicalRole(role))) {
            throw new CancelException(403, "Only Admin can bring back a skipped tender.");
        }
        Tender tender = lockTender(tenderId);
        if (!isSkipped(tender)) throw new CancelException(409, "This tender is not skipped.");
        TenderCancelRequest approved = cancelRepository
                .findFirstByTenderIdAndStatusOrderByRequestedAtDesc(tenderId, TenderCancelRequest.APPROVED).orElse(null);
        String back = approved != null ? approved.getStatusBeforeSkip() : null;
        if (back == null || back.isBlank() || SKIPPED.equalsIgnoreCase(back)) {
            boolean assigned = tender.getMisExecutive() != null && !tender.getMisExecutive().isBlank();
            back = assigned ? "Participating" : "Issued";
        }
        tender.setStatus(back);
        tenderRepository.save(tender);
        if (approved != null) {
            approved.setStatus(TenderCancelRequest.RESTORED);
            approved.setRestoredBy(username);
            approved.setRestoredAt(LocalDateTime.now());
            cancelRepository.save(approved);
        }
        history(tenderId, SKIPPED, back, username);
        log(username, role, "Restored Skipped Tender", tenderId,
                "Brought the skipped tender back; status is " + back + " again and work continues from the step it was at.");
        return tender;
    }

    private void skip(Tender tender, TenderCancelRequest req, String role, String username, String comment) {
        String before = tender.getStatus();
        req.setStatus(TenderCancelRequest.APPROVED);
        req.setReviewedBy(username);
        req.setReviewedRole(WorkflowPermissions.canonicalRole(role));
        req.setReviewComment(comment);
        req.setReviewedAt(LocalDateTime.now());
        req.setStatusBeforeSkip(before);
        cancelRepository.save(req);

        tender.setStatus(SKIPPED);
        tenderRepository.save(tender);

        // Open approvals for this tender leave every queue. If Admin restores the tender, the approval
        // clean-up (ApprovalReconcileService) opens again the ones its step needs.
        List<TenderApprovalRequest> open = approvalRepository.findByTenderIdOrderByCreatedAtDesc(tender.getId());
        for (TenderApprovalRequest a : open) {
            if ("PENDING".equalsIgnoreCase(a.getStatus())) {
                approvalRepository.delete(a);
            }
        }
        history(tender.getId(), before, SKIPPED, username);
    }

    private Tender lockTender(String tenderId) {
        Tender tender = tenderId == null ? null : entityManager.find(Tender.class, tenderId, LockModeType.PESSIMISTIC_WRITE);
        if (tender == null) throw new CancelException(404, "Tender not found.");
        return tender;
    }

    private static String clean(String text) {
        if (text == null) return "";
        String t = text.trim();
        return t.length() > MAX_TEXT ? t.substring(0, MAX_TEXT) : t;
    }

    private static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date());
    }

    private void log(String username, String role, String action, String tenderId, String details) {
        try {
            activityLogRepository.save(new ActivityLog(username, WorkflowPermissions.canonicalRole(role), action, tenderId, now(), details));
        } catch (Exception e) {
            System.err.println("[TenderCancelService] Could not save activity log for tender " + tenderId + ": " + e.getMessage());
        }
    }

    private void history(String tenderId, String from, String to, String username) {
        try {
            statusHistoryRepository.save(new StatusHistory(tenderId, from, to, username, now()));
        } catch (Exception e) {
            System.err.println("[TenderCancelService] Could not save status history for tender " + tenderId + ": " + e.getMessage());
        }
    }
}
