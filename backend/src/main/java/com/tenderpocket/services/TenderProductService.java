package com.tenderpocket.services;

import com.tenderpocket.models.Tender;
import com.tenderpocket.models.TenderProduct;
import com.tenderpocket.repositories.TenderProductRepository;
import com.tenderpocket.repositories.TenderRepository;
import com.tenderpocket.services.TenderProductLines.Line;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * The list of products a tender asks for. The MIS Team enters the products and quantities when it
 * assigns the tender; the Tender Executive enters a model number for each product before the
 * technical specification and the bid documents are generated.
 */
@Service
public class TenderProductService {

    public static final int MAX_PRODUCTS = 50;
    public static final int MAX_QUANTITY = 10_000_000;

    /** After submission the product list is part of the submitted bid and no longer changes. */
    private static final Set<String> LOCKED_STAGES = Set.of("SUBMITTED", "WIN_LOSS_PENDING", "WON", "LOST", "UNABLE_TO_SUBMIT");

    @Autowired
    private TenderProductRepository productRepository;

    @Autowired
    private TenderRepository tenderRepository;

    public List<TenderProduct> saved(String tenderId) {
        return productRepository.findByTenderIdOrderByDisplayOrderAscIdAsc(tenderId);
    }

    /**
     * The saved products, or for a tender that has none yet (a single-product tender, or one assigned
     * before this list existed) one product made from the tender's own product name and bid quantity.
     */
    public List<Line> linesOrDefault(Tender tender) {
        return linesOrDefault(tender, null);
    }

    public List<Line> linesOrDefault(Tender tender, String fallbackModel) {
        List<TenderProduct> saved = saved(tender.getId());
        if (!saved.isEmpty()) {
            return saved.stream().map(p -> new Line(p.getProductName(), p.getQuantity(), p.getModelNumber())).toList();
        }
        String model = fallbackModel != null && !fallbackModel.isBlank() ? fallbackModel.trim()
                : (tender.getOfferedModel() != null ? tender.getOfferedModel().trim() : "");
        if ("-".equals(model)) model = "";
        return List.of(new Line(defaultProductName(tender), tender.getBidQty(), model));
    }

    public static String defaultProductName(Tender tender) {
        for (String name : new String[]{tender.getProductNameAsPerTender(), tender.getProductNameAsPerMarken(), tender.getTitle()}) {
            if (name != null && !name.isBlank()) return name.trim();
        }
        return "Product";
    }

    /** Names of the products that still have no model number. */
    public static List<String> withoutModelNumber(List<Line> lines) {
        return lines.stream().filter(line -> line.model().isEmpty() || "-".equals(line.model())).map(Line::name).toList();
    }

    public static boolean isLocked(Tender tender) {
        String stage = tender.getCurrentStage();
        return stage != null && LOCKED_STAGES.contains(stage.trim().toUpperCase(Locale.ROOT));
    }

    /**
     * Replaces the tender's product list. With every quantity known, the tender's bid quantity becomes
     * the total of the product quantities.
     *
     * @throws IllegalArgumentException with a message for the user when the list is not valid
     */
    @Transactional
    public List<TenderProduct> replace(Tender tender, List<Map<String, Object>> rawProducts, String username) {
        List<Line> lines = validate(rawProducts);
        productRepository.deleteByTenderId(tender.getId());
        productRepository.flush();
        String now = LocalDateTime.now().toString();
        List<TenderProduct> rows = new ArrayList<>();
        int order = 0;
        for (Line line : lines) {
            TenderProduct row = new TenderProduct(tender.getId(), line.name(), line.quantity(),
                    line.model().isEmpty() ? null : line.model(), order++);
            row.setUpdatedBy(username);
            row.setUpdatedAt(now);
            rows.add(row);
        }
        List<TenderProduct> savedRows = productRepository.saveAll(rows);

        Integer total = TenderProductLines.totalQuantity(lines);
        boolean changed = false;
        if (total != null && !total.equals(tender.getBidQty())) {
            tender.setBidQty(total);
            changed = true;
        }
        // A one-product tender keeps its single model number on the tender too, as before this list existed.
        String singleModel = lines.size() == 1 ? lines.get(0).model() : "";
        if (!singleModel.isEmpty() && !singleModel.equals(tender.getOfferedModel())) {
            tender.setOfferedModel(singleModel);
            changed = true;
        }
        if (changed) tenderRepository.save(tender);
        return savedRows;
    }

    /** Whether a new list has the tender's present products and quantities, so that only model numbers differ. */
    public boolean sameProducts(Tender tender, List<Map<String, Object>> rawProducts) {
        List<String> before = linesOrDefault(tender).stream().map(l -> l.name().toLowerCase(Locale.ROOT) + "|" + l.quantityText()).sorted().toList();
        List<String> after = validate(rawProducts).stream().map(l -> l.name().toLowerCase(Locale.ROOT) + "|" + l.quantityText()).sorted().toList();
        return before.equals(after);
    }

    @Transactional
    public void deleteFor(String tenderId) {
        productRepository.deleteByTenderId(tenderId);
    }

    static List<Line> validate(List<Map<String, Object>> rawProducts) {
        if (rawProducts == null || rawProducts.isEmpty()) {
            throw new IllegalArgumentException("Add at least one product.");
        }
        if (rawProducts.size() > MAX_PRODUCTS) {
            throw new IllegalArgumentException("A tender can have at most " + MAX_PRODUCTS + " products.");
        }
        boolean several = rawProducts.size() > 1;
        List<Line> lines = new ArrayList<>();
        Set<String> names = new HashSet<>();
        int position = 0;
        for (Map<String, Object> raw : rawProducts) {
            position++;
            String label = "Product " + position;
            String name = raw == null ? "" : Objects.toString(raw.get("name"), "").trim().replaceAll("\\s+", " ");
            if (name.isEmpty()) throw new IllegalArgumentException(label + ": enter the product name.");
            if (name.length() > 500) throw new IllegalArgumentException(label + ": the product name is too long.");
            if (!names.add(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("\"" + name + "\" is entered twice. Each product must have a different name.");
            }
            Integer quantity = parseQuantity(raw.get("quantity"), name);
            if (quantity == null && several) {
                throw new IllegalArgumentException("Enter the quantity of \"" + name + "\".");
            }
            String model = Objects.toString(raw.get("modelNumber"), "").trim();
            if (model.length() > 128) throw new IllegalArgumentException("The model number of \"" + name + "\" is too long.");
            lines.add(new Line(name, quantity, model));
        }
        return lines;
    }

    private static Integer parseQuantity(Object raw, String name) {
        if (raw == null) return null;
        String text = raw.toString().trim();
        if (text.isEmpty()) return null;
        try {
            double value = Double.parseDouble(text);
            if (value != Math.rint(value)) throw new IllegalArgumentException("The quantity of \"" + name + "\" must be a whole number.");
            if (value < 1) throw new IllegalArgumentException("The quantity of \"" + name + "\" must be at least 1.");
            if (value > MAX_QUANTITY) throw new IllegalArgumentException("The quantity of \"" + name + "\" is too large.");
            return (int) value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("The quantity of \"" + name + "\" must be a number.");
        }
    }
}
