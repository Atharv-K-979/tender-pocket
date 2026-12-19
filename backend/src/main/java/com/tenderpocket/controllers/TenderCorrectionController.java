package com.tenderpocket.controllers;

import com.tenderpocket.config.WorkflowPermissions;
import com.tenderpocket.services.CorrectionStep;
import com.tenderpocket.services.TenderCorrectionService;
import com.tenderpocket.services.TenderCorrectionService.CorrectionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.function.Supplier;

/**
 * Reopen for correction:
 * GET  /api/tenders/corrections                        corrections waiting for the caller's check
 * GET  /api/tenders/{id}/corrections                   the tender's steps, open corrections and history
 * POST /api/tenders/{id}/corrections                   reopen a step: {step, reason}
 * POST /api/tenders/{id}/corrections/confirm           "Still correct": {step, recheckIds}
 * POST /api/tenders/{id}/corrections/bid-docs-version  a new bid package was generated: {version}
 * POST /api/tenders/{id}/corrections/{cid}/submit      the corrected values
 * POST /api/tenders/{id}/corrections/{cid}/review      {decision: APPROVE | REJECT, comment, ...}
 * POST /api/tenders/{id}/corrections/{cid}/cancel
 * File uploads for a correction are in TenderController, next to the other uploads.
 */
@RestController
@RequestMapping("/api/tenders")
public class TenderCorrectionController {

    @Autowired private TenderCorrectionService correctionService;

    @GetMapping("/corrections")
    public ResponseEntity<?> waiting() {
        return answer(() -> Map.of("success", true,
                "corrections", correctionService.waitingForCheck(WorkflowPermissions.role(), WorkflowPermissions.username())));
    }

    @GetMapping("/{id}/corrections")
    public ResponseEntity<?> view(@PathVariable("id") String id) {
        return answer(() -> correctionService.view(id, WorkflowPermissions.role(), WorkflowPermissions.username()));
    }

    @PostMapping("/{id}/corrections")
    public ResponseEntity<?> reopen(@PathVariable("id") String id, @RequestBody(required = false) Map<String, Object> body) {
        return answer(() -> {
            correctionService.reopen(id, text(body, "step"), text(body, "reason"), WorkflowPermissions.role(), WorkflowPermissions.username());
            return done("The step is open for correction. Final submission is locked until it is finished.");
        });
    }

    @PostMapping("/{id}/corrections/confirm")
    public ResponseEntity<?> confirm(@PathVariable("id") String id, @RequestBody(required = false) Map<String, Object> body) {
        List<Long> ids = new ArrayList<>();
        if (body != null && body.get("recheckIds") instanceof List<?> list) {
            for (Object item : list) if (item instanceof Number n) ids.add(n.longValue());
        }
        return answer(() -> {
            correctionService.confirmStillCorrect(id, text(body, "step"), ids, WorkflowPermissions.role(), WorkflowPermissions.username());
            return done("Confirmed.");
        });
    }

    @PostMapping("/{id}/corrections/bid-docs-version")
    public ResponseEntity<?> bidDocsVersion(@PathVariable("id") String id, @RequestBody(required = false) Map<String, Object> body) {
        if (!WorkflowPermissions.allowed(WorkflowPermissions.Action.GENERATE_BIDS)) return WorkflowPermissions.denied();
        int version = body != null && body.get("version") instanceof Number n ? n.intValue() : 0;
        return answer(() -> Map.of("success", true,
                "recorded", correctionService.recordNewVersion(id, CorrectionStep.BID_DOCS, version)));
    }

    @PostMapping("/{id}/corrections/{correctionId}/submit")
    public ResponseEntity<?> submit(@PathVariable("id") String id, @PathVariable("correctionId") Long correctionId,
                                    @RequestBody(required = false) Map<String, Object> body) {
        return answer(() -> {
            var c = correctionService.submit(id, correctionId, body == null ? Map.of() : body,
                    WorkflowPermissions.role(), WorkflowPermissions.username());
            return done(c.isActive() ? "Correction sent for checking." : "Correction saved.");
        });
    }

    @PostMapping("/{id}/corrections/{correctionId}/review")
    public ResponseEntity<?> review(@PathVariable("id") String id, @PathVariable("correctionId") Long correctionId,
                                    @RequestBody(required = false) Map<String, Object> body) {
        String decision = text(body, "decision").toUpperCase(Locale.ROOT);
        if (!List.of("APPROVE", "REJECT").contains(decision)) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "error", "decision must be APPROVE or REJECT"));
        }
        boolean approve = "APPROVE".equals(decision);
        return answer(() -> {
            correctionService.review(id, correctionId, approve, text(body, "comment"), body,
                    WorkflowPermissions.role(), WorkflowPermissions.username());
            return done(approve ? "Correction approved." : "Correction sent back to its owner.");
        });
    }

    @PostMapping("/{id}/corrections/{correctionId}/cancel")
    public ResponseEntity<?> cancel(@PathVariable("id") String id, @PathVariable("correctionId") Long correctionId) {
        return answer(() -> {
            correctionService.cancel(id, correctionId, WorkflowPermissions.role(), WorkflowPermissions.username());
            return done("Correction cancelled. Nothing was changed.");
        });
    }

    private static Map<String, Object> done(String message) {
        return Map.of("success", true, "message", message);
    }

    private static String text(Map<String, Object> body, String key) {
        return body == null ? "" : Objects.toString(body.get(key), "").trim();
    }

    private static ResponseEntity<?> answer(Supplier<Map<String, Object>> action) {
        if (WorkflowPermissions.role().isEmpty()) return WorkflowPermissions.denied();
        try {
            return ResponseEntity.ok(action.get());
        } catch (CorrectionException e) {
            return ResponseEntity.status(e.getStatus()).body(Map.of("success", false, "error", e.getMessage()));
        }
    }
}
