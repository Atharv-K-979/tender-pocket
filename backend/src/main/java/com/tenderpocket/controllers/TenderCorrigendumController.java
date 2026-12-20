package com.tenderpocket.controllers;

import com.tenderpocket.config.WorkflowPermissions;
import com.tenderpocket.services.TenderCorrectionService.CorrectionException;
import com.tenderpocket.services.TenderCorrigendumService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Corrigenda of a tender:
 * GET  /api/tenders/corrigenda                 tenders whose corrigendum waits for MIS Team or Admin
 * GET  /api/tenders/{id}/corrigenda            the tender's corrigenda, newest first, and who may do what
 * POST /api/tenders/{id}/corrigenda            added by hand: published, end_date, opening_date, note, file
 * POST /api/tenders/{id}/corrigenda/decide     {decision: REOPEN | CONTINUE, ids: [the ones shown]}
 * POST /api/tenders/{id}/corrigenda/request    another team asks to reopen: {reason}
 */
@RestController
@RequestMapping("/api/tenders")
public class TenderCorrigendumController {

    @Autowired private TenderCorrigendumService corrigendumService;

    @GetMapping("/corrigenda")
    public ResponseEntity<?> waiting() {
        return answer(() -> Map.of("success", true, "tenders", corrigendumService.waitingForDecision(WorkflowPermissions.role())));
    }

    @GetMapping("/{id}/corrigenda")
    public ResponseEntity<?> view(@PathVariable("id") String id) {
        return answer(() -> corrigendumService.view(id, WorkflowPermissions.role(), WorkflowPermissions.username()));
    }

    @PostMapping(value = "/{id}/corrigenda", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> add(@PathVariable("id") String id,
                                 @RequestParam(value = "published", required = false) String published,
                                 @RequestParam(value = "end_date", required = false) String endDate,
                                 @RequestParam(value = "opening_date", required = false) String openingDate,
                                 @RequestParam(value = "note", required = false) String note,
                                 @RequestParam(value = "file", required = false) MultipartFile file) {
        return answer(() -> {
            try {
                corrigendumService.add(id, published, endDate, openingDate, note,
                        file == null ? null : file.getOriginalFilename(), file == null ? null : file.getBytes(),
                        file == null ? null : file.getContentType(), WorkflowPermissions.role(), WorkflowPermissions.username());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return done("Corrigendum added.");
        });
    }

    @PostMapping("/{id}/corrigenda/decide")
    public ResponseEntity<?> decide(@PathVariable("id") String id, @RequestBody(required = false) Map<String, Object> body) {
        String decision = text(body, "decision").toUpperCase(Locale.ROOT);
        if (!List.of("REOPEN", "CONTINUE").contains(decision)) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "error", "decision must be REOPEN or CONTINUE"));
        }
        List<Long> ids = new ArrayList<>();
        if (body.get("ids") instanceof List<?> list) {
            for (Object item : list) if (item instanceof Number n) ids.add(n.longValue());
        }
        return answer(() -> done(corrigendumService.decide(id, "REOPEN".equals(decision), ids,
                WorkflowPermissions.role(), WorkflowPermissions.username())));
    }

    @PostMapping("/{id}/corrigenda/request")
    public ResponseEntity<?> request(@PathVariable("id") String id, @RequestBody(required = false) Map<String, Object> body) {
        return answer(() -> {
            corrigendumService.request(id, text(body, "reason"), WorkflowPermissions.role(), WorkflowPermissions.username());
            return done("Request sent to MIS Team and Admin.");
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
