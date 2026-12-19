package com.tenderpocket.controllers;

import com.tenderpocket.config.WorkflowPermissions;
import com.tenderpocket.models.ActivityLog;
import com.tenderpocket.models.Tender;
import com.tenderpocket.models.TenderProduct;
import com.tenderpocket.repositories.ActivityLogRepository;
import com.tenderpocket.repositories.TenderRepository;
import com.tenderpocket.services.CorrectionStep;
import com.tenderpocket.services.TenderCorrectionService;
import com.tenderpocket.services.TenderProductLines;
import com.tenderpocket.services.TenderProductService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.text.SimpleDateFormat;
import java.util.*;

/**
 * GET  /api/tenders/{id}/products  the tender's products (name, quantity, model number)
 * PUT  /api/tenders/{id}/products  replace them: MIS Team at assignment, Tender Executive or MIS Team later
 */
@RestController
@RequestMapping("/api/tenders")
public class TenderProductController {

    private static final Set<String> EDITORS = Set.of("MIS Team", "Tender Executive");

    @Autowired
    private TenderRepository tenderRepository;

    @Autowired
    private TenderProductService tenderProductService;

    @Autowired
    private ActivityLogRepository activityLogRepository;

    @Autowired(required = false)
    private TenderCorrectionService correctionService;

    @GetMapping("/{id}/products")
    public ResponseEntity<?> list(@PathVariable("id") String id) {
        Optional<Tender> opt = tenderRepository.findById(id);
        if (opt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("success", false, "error", "Tender not found"));
        }
        Tender tender = opt.get();
        boolean saved = !tenderProductService.saved(id).isEmpty();
        return ResponseEntity.ok(response(tender, tenderProductService.linesOrDefault(tender), saved));
    }

    @PutMapping("/{id}/products")
    public ResponseEntity<?> replace(@PathVariable("id") String id, @RequestBody Map<String, Object> body) {
        String role = WorkflowPermissions.role();
        if (!EDITORS.contains(role)) return WorkflowPermissions.denied();
        Optional<Tender> opt = tenderRepository.findById(id);
        if (opt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("success", false, "error", "Tender not found"));
        }
        Tender tender = opt.get();
        // After submission only model numbers change, and only while a document step is reopened for correction.
        boolean locked = TenderProductService.isLocked(tender);
        boolean modelsOnly = locked && correctionService != null
                && (correctionService.withOwner(id, CorrectionStep.TECH_SPEC).isPresent()
                    || correctionService.withOwner(id, CorrectionStep.BID_DOCS).isPresent());
        if (locked && !modelsOnly) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("success", false,
                    "error", "This tender is already submitted, so its products can no longer be changed."));
        }

        List<Map<String, Object>> products = new ArrayList<>();
        if (body.get("products") instanceof List<?> rawList) {
            for (Object item : rawList) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> product = new LinkedHashMap<>();
                    map.forEach((key, value) -> product.put(String.valueOf(key), value));
                    products.add(product);
                } else {
                    products.add(null);
                }
            }
        }

        String username = WorkflowPermissions.username();
        List<TenderProduct> saved;
        try {
            if (modelsOnly && !tenderProductService.sameProducts(tender, products)) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("success", false,
                        "error", "This tender is already submitted. Here only model numbers can be corrected; products and quantities are corrected in the Assignment step."));
            }
            saved = tenderProductService.replace(tender, products, username);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "error", e.getMessage()));
        }

        List<TenderProductLines.Line> lines = saved.stream()
                .map(p -> new TenderProductLines.Line(p.getProductName(), p.getQuantity(), p.getModelNumber())).toList();
        StringBuilder details = new StringBuilder("Products: ");
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) details.append("; ");
            details.append(TenderProductLines.summary(lines.get(i)));
        }
        // The activity log keeps at most 255 characters of details.
        String logDetails = details.length() > 255 ? details.substring(0, 252) + "..." : details.toString();
        activityLogRepository.save(new ActivityLog(username, role, "Updated Tender Products", id,
                new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()), logDetails));

        return ResponseEntity.ok(response(tender, lines, true));
    }

    private Map<String, Object> response(Tender tender, List<TenderProductLines.Line> lines, boolean saved) {
        List<Map<String, Object>> products = new ArrayList<>();
        for (TenderProductLines.Line line : lines) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", line.name());
            item.put("quantity", line.quantity());
            item.put("modelNumber", line.model());
            products.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        out.put("saved", saved);
        out.put("products", products);
        out.put("totalQuantity", TenderProductLines.totalQuantity(lines));
        out.put("missingModelNumbers", TenderProductService.withoutModelNumber(lines));
        out.put("locked", TenderProductService.isLocked(tender));
        out.put("bidQty", tender.getBidQty());
        return out;
    }
}
