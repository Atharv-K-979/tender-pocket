package com.tenderpocket.controllers;

import com.tenderpocket.config.WorkflowPermissions;
import com.tenderpocket.models.Tender;
import com.tenderpocket.models.TenderCancelRequest;
import com.tenderpocket.repositories.TenderCancelRequestRepository;
import com.tenderpocket.repositories.TenderRepository;
import com.tenderpocket.services.TenderCancelService;
import com.tenderpocket.services.TenderCancelService.CancelException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Cancel a tender: ask (any team), approve or reject (MIS Team or Admin), withdraw (the person who asked),
 * and bring a skipped tender back (Admin).
 */
@RestController
@RequestMapping("/api/tenders")
public class TenderCancelController {

    @Autowired private TenderCancelService cancelService;
    @Autowired private TenderCancelRequestRepository cancelRepository;
    @Autowired private TenderRepository tenderRepository;

    /** The tender's cancel requests (newest first) and what the caller may do. */
    @GetMapping("/{id}/cancel-request")
    public ResponseEntity<?> forTender(@PathVariable("id") String id) {
        String role = WorkflowPermissions.role();
        String username = WorkflowPermissions.username();
        if (role.isEmpty()) return WorkflowPermissions.denied();
        Optional<Tender> opt = tenderRepository.findById(id);
        if (opt.isEmpty()) return ResponseEntity.status(404).body(Map.of("success", false, "error", "Tender not found"));
        Tender tender = opt.get();
        List<TenderCancelRequest> requests = cancelRepository.findByTenderIdOrderByRequestedAtDesc(id);
        TenderCancelRequest pending = requests.stream()
                .filter(r -> TenderCancelRequest.PENDING.equals(r.getStatus())).findFirst().orElse(null);
        boolean skipped = TenderCancelService.isSkipped(tender);
        boolean approver = TenderCancelService.isApprover(role);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("success", true);
        resp.put("skipped", skipped);
        resp.put("pending", pending != null ? toMap(pending, tender) : null);
        resp.put("requests", requests.stream().map(r -> toMap(r, tender)).toList());
        resp.put("canRequest", pending == null && TenderCancelService.whyNotCancellable(tender) == null
                && TenderCancelService.mayRequest(tender, role, username));
        resp.put("cancelsDirectly", approver);
        resp.put("canReview", approver && pending != null);
        resp.put("canWithdraw", pending != null && username.equalsIgnoreCase(pending.getRequestedBy()));
        resp.put("canRestore", skipped && "Admin".equals(WorkflowPermissions.canonicalRole(role)));
        return ResponseEntity.ok(resp);
    }

    /** Ask to cancel. MIS Team and Admin skip the tender at once. Body: {reason}. */
    @PostMapping("/{id}/cancel-request")
    public ResponseEntity<?> request(@PathVariable("id") String id, @RequestBody(required = false) Map<String, Object> body) {
        String role = WorkflowPermissions.role();
        if (role.isEmpty()) return WorkflowPermissions.denied();
        String reason = body != null && body.get("reason") != null ? body.get("reason").toString() : "";
        try {
            TenderCancelRequest req = cancelService.request(id, reason, role, WorkflowPermissions.username());
            boolean skipped = TenderCancelRequest.APPROVED.equals(req.getStatus());
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "skipped", skipped,
                    "message", skipped ? "The tender is cancelled and tagged Skipped."
                            : "Cancel request sent to MIS Team and Admin for approval."));
        } catch (CancelException e) {
            return error(e);
        }
    }

    /** Approve or reject. Body: {decision: "APPROVE" | "REJECT", comment}. */
    @PostMapping("/cancel-requests/{requestId}/review")
    public ResponseEntity<?> review(@PathVariable("requestId") Long requestId, @RequestBody(required = false) Map<String, Object> body) {
        String role = WorkflowPermissions.role();
        if (role.isEmpty()) return WorkflowPermissions.denied();
        String decision = body != null && body.get("decision") != null ? body.get("decision").toString().trim().toUpperCase(Locale.ROOT) : "";
        if (!List.of("APPROVE", "REJECT").contains(decision)) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "error", "decision must be APPROVE or REJECT"));
        }
        String comment = body.get("comment") != null ? body.get("comment").toString() : "";
        try {
            boolean approve = "APPROVE".equals(decision);
            cancelService.review(requestId, approve, comment, role, WorkflowPermissions.username());
            return ResponseEntity.ok(Map.of("success", true,
                    "message", approve ? "Approved. The tender is now tagged Skipped." : "Rejected. The tender continues as before."));
        } catch (CancelException e) {
            return error(e);
        }
    }

    @PostMapping("/cancel-requests/{requestId}/withdraw")
    public ResponseEntity<?> withdraw(@PathVariable("requestId") Long requestId) {
        String role = WorkflowPermissions.role();
        if (role.isEmpty()) return WorkflowPermissions.denied();
        try {
            cancelService.withdraw(requestId, role, WorkflowPermissions.username());
            return ResponseEntity.ok(Map.of("success", true, "message", "Cancel request withdrawn."));
        } catch (CancelException e) {
            return error(e);
        }
    }

    /** Admin only: the skipped tender gets its earlier status back and continues from its step. */
    @PostMapping("/{id}/restore")
    public ResponseEntity<?> restore(@PathVariable("id") String id) {
        String role = WorkflowPermissions.role();
        if (role.isEmpty()) return WorkflowPermissions.denied();
        try {
            Tender t = cancelService.restore(id, role, WorkflowPermissions.username());
            return ResponseEntity.ok(Map.of("success", true, "status", t.getStatus(),
                    "message", "The tender is back to " + t.getStatus() + "."));
        } catch (CancelException e) {
            return error(e);
        }
    }

    /** MIS Team and Admin: cancel requests by status (PENDING by default, or ALL), with tender details. */
    /**
     * status: PENDING (default), HISTORY (every handled request), ALL, or one outcome: APPROVED (also
     * the ones later brought back), REJECTED, WITHDRAWN. search: part of the tender title, reference,
     * authority or ID.
     */
    @GetMapping("/cancel-requests")
    public ResponseEntity<?> list(@RequestParam(value = "status", required = false, defaultValue = "PENDING") String status,
                                  @RequestParam(value = "search", required = false) String search) {
        String role = WorkflowPermissions.role();
        if (!TenderCancelService.isApprover(role)) return WorkflowPermissions.denied();
        String s = status.trim().toUpperCase(Locale.ROOT);
        List<TenderCancelRequest> requests = "PENDING".equals(s)
                ? cancelRepository.findByStatusOrderByRequestedAtDesc(TenderCancelRequest.PENDING)
                : cancelRepository.findAllByOrderByRequestedAtDesc().stream().filter(r -> switch (s) {
                    case "ALL" -> true;
                    case "HISTORY" -> !TenderCancelRequest.PENDING.equals(r.getStatus());
                    case "APPROVED" -> TenderCancelRequest.APPROVED.equals(r.getStatus())
                            || TenderCancelRequest.RESTORED.equals(r.getStatus());
                    default -> s.equals(r.getStatus());
                }).toList();
        Map<String, Tender> tenders = new HashMap<>();
        tenderRepository.findAllById(requests.stream().map(TenderCancelRequest::getTenderId).distinct().toList())
                .forEach(t -> tenders.put(t.getId(), t));
        String needle = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> items = requests.stream()
                .filter(r -> needle.isEmpty() || matches(r, tenders.get(r.getTenderId()), needle))
                .map(r -> toMap(r, tenders.get(r.getTenderId())))
                .toList();
        return ResponseEntity.ok(Map.of("success", true, "requests", items,
                "pendingCount", cancelRepository.countByStatus(TenderCancelRequest.PENDING)));
    }

    private static boolean matches(TenderCancelRequest r, Tender t, String needle) {
        java.util.function.Predicate<String> has = v -> v != null && v.toLowerCase(Locale.ROOT).contains(needle);
        return has.test(r.getTenderId()) || has.test(r.getRequestedBy()) || has.test(r.getReason())
                || (t != null && (has.test(t.getTitle()) || has.test(t.getRefNo()) || has.test(t.getAuthority())));
    }

    private static Map<String, Object> toMap(TenderCancelRequest r, Tender t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("tenderId", r.getTenderId());
        m.put("status", r.getStatus());
        m.put("reason", r.getReason());
        m.put("requestedBy", r.getRequestedBy());
        m.put("requestedRole", r.getRequestedRole());
        m.put("requestedAt", iso(r.getRequestedAt()));
        m.put("stageAtRequest", r.getStageAtRequest());
        m.put("reviewedBy", r.getReviewedBy());
        m.put("reviewedRole", r.getReviewedRole());
        m.put("reviewComment", r.getReviewComment());
        m.put("reviewedAt", iso(r.getReviewedAt()));
        m.put("restoredBy", r.getRestoredBy());
        m.put("restoredAt", iso(r.getRestoredAt()));
        if (t != null) {
            m.put("tenderTitle", t.getTitle());
            m.put("refNo", t.getRefNo());
            m.put("authority", t.getAuthority());
            m.put("dueDate", t.getDueDate());
            m.put("misExecutive", t.getMisExecutive());
            m.put("tenderStatus", t.getStatus());
        }
        return m;
    }

    /** The server keeps local times without a zone; the browser needs the offset to show them in IST. */
    private static String iso(java.time.LocalDateTime t) {
        return t == null ? null : t.atZone(java.time.ZoneId.systemDefault()).toOffsetDateTime().toString();
    }

    private static ResponseEntity<?> error(CancelException e) {
        return ResponseEntity.status(e.getStatus()).body(Map.of("success", false, "error", e.getMessage()));
    }
}
