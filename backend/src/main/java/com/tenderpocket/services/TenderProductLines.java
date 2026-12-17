package com.tenderpocket.services;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.*;

/**
 * The products of a tender (name, quantity, offered model number) as the document generators see them.
 * They travel in the generator's data map under {@link #DATA_KEY} as JSON, so every renderer can show
 * each product with its own model number.
 */
public final class TenderProductLines {

    public static final String DATA_KEY = "tenderProducts";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> FILLER_WORDS = Set.of("the", "of", "and", "for", "with", "a", "an", "to",
            "item", "items", "technical", "specification", "specifications", "schedule", "no", "type", "unit", "units");

    public record Line(String name, Integer quantity, String modelNumber) {
        public String model() { return modelNumber == null ? "" : modelNumber.trim(); }
        public String quantityText() { return quantity == null ? "" : String.valueOf(quantity); }
    }

    private TenderProductLines() {}

    public static String toJson(List<Line> lines) {
        try {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Line line : lines) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", line.name());
                item.put("quantity", line.quantity());
                item.put("modelNumber", line.model());
                out.add(item);
            }
            return JSON.writeValueAsString(out);
        } catch (Exception e) {
            return "[]";
        }
    }

    /** The products put in the data map, or an empty list when there are none (older callers). */
    public static List<Line> from(Map<String, String> data) {
        String raw = data == null ? null : data.get(DATA_KEY);
        if (raw == null || raw.isBlank()) return List.of();
        try {
            List<Map<String, Object>> items = JSON.readValue(raw, new TypeReference<List<Map<String, Object>>>() {});
            List<Line> lines = new ArrayList<>();
            for (Map<String, Object> item : items) {
                String name = Objects.toString(item.get("name"), "").trim();
                if (name.isEmpty()) continue;
                Integer quantity = null;
                Object q = item.get("quantity");
                if (q instanceof Number number) quantity = number.intValue();
                else if (q != null && !q.toString().isBlank()) {
                    try { quantity = Integer.parseInt(q.toString().trim()); } catch (NumberFormatException ignored) {}
                }
                lines.add(new Line(name, quantity, Objects.toString(item.get("modelNumber"), "").trim()));
            }
            return List.copyOf(lines);
        } catch (Exception e) {
            return List.of();
        }
    }

    /** Sum of the quantities, or null when any product has no quantity. */
    public static Integer totalQuantity(List<Line> lines) {
        if (lines.isEmpty()) return null;
        int total = 0;
        for (Line line : lines) {
            if (line.quantity() == null) return null;
            total += line.quantity();
        }
        return total;
    }

    /**
     * The tender product a specification section belongs to. With one product every section is that
     * product. With several, the section name must point to exactly one product (same name, one name
     * inside the other, its short form such as "ILR", its model number, or clearly the most shared words);
     * otherwise null, so a wrong model number is never printed.
     */
    public static Line forSection(List<Line> lines, String sectionName) {
        if (lines.isEmpty()) return null;
        if (lines.size() == 1) return lines.get(0);
        return match(lines, sectionName);
    }

    /**
     * The product sections of a document that have no product with a model number in the list, named
     * without the quantity notes the document adds ("Modular Operation Theatre ( 1 Unit )" is
     * "Modular Operation Theatre") and each named once. A document with one section for a one-product
     * list is that product; otherwise every section must point to listed products: exactly one, or for a
     * section that names several products ("Solar Panel and Dental Chair"), each of them. A section made
     * only of products already named elsewhere is not asked for again.
     */
    public static List<String> sectionsWithoutModel(List<Line> lines, List<String> sectionNames) {
        if (lines.size() == 1 && sectionNames.size() <= 1) {
            return lines.get(0).model().isEmpty() ? sectionNames.stream().map(TenderProductLines::cleanSectionName).toList() : List.of();
        }
        LinkedHashMap<String, String> missing = new LinkedHashMap<>();
        Set<String> known = new HashSet<>();
        for (Line line : lines) known.add(key(line.name()));
        for (String section : sectionNames) known.add(key(cleanSectionName(section)));
        for (String section : sectionNames) {
            List<Line> products = productsInSection(lines, section);
            if (!products.isEmpty() && products.stream().noneMatch(line -> line.model().isEmpty())) continue;
            String name = cleanSectionName(section);
            if (name.isEmpty()) continue;
            missing.putIfAbsent(key(name), name);
        }
        // "A and B" is asked for only when A or B is not named on its own anywhere.
        missing.entrySet().removeIf(entry -> {
            List<String> parts = parts(entry.getValue());
            return parts.size() > 1 && parts.stream().allMatch(part -> known.contains(key(part)) && !key(part).equals(entry.getKey()));
        });
        return List.copyOf(missing.values());
    }

    /**
     * The listed products a section is about: the one product it points to, or for a section naming
     * several products, every listed product named in it. Empty when it is not clear.
     */
    public static List<Line> productsInSection(List<Line> lines, String sectionName) {
        Line single = match(lines, sectionName);
        if (single != null) return List.of(single);
        String sectionText = String.join(" ", words(cleanSectionName(sectionName == null ? "" : sectionName)));
        if (sectionText.isEmpty()) return List.of();
        List<Line> named = lines.stream().filter(line -> {
            String name = String.join(" ", words(line.name()));
            return !name.isEmpty() && contains(sectionText, name);
        }).toList();
        return named.size() > 1 ? named : List.of();
    }

    /** The section name without quantity notes such as "( 1 Unit )", "(7)" or "( 1 set )". */
    public static String cleanSectionName(String sectionName) {
        if (sectionName == null) return "";
        return sectionName
                .replaceAll("(?i)\\(\\s*\\d+(?:\\.\\d+)?\\s*(?:nos?\\.?|numbers?|units?|sets?|pieces?|pcs\\.?|each|qty)?\\s*\\)", " ")
                .replaceAll("\\s+", " ").trim()
                .replaceAll("[\\s,;:-]+$", "").trim();
    }

    private static List<String> parts(String name) {
        List<String> out = new ArrayList<>();
        for (String part : name.split("(?i)\\s+and\\s+|\\s*[,;&]\\s*|\\s+\\+\\s+")) {
            if (!part.isBlank()) out.add(part.trim());
        }
        return out;
    }

    private static String key(String name) {
        return String.join(" ", words(cleanSectionName(name)));
    }

    private static Line match(List<Line> lines, String rawSectionName) {
        if (lines.isEmpty() || rawSectionName == null || rawSectionName.isBlank()) return null;
        String sectionName = cleanSectionName(rawSectionName);
        List<String> section = words(sectionName);
        String sectionText = String.join(" ", section);
        if (sectionText.isEmpty()) return null;

        Line only = unique(lines, line -> String.join(" ", words(line.name())).equals(sectionText));
        if (only != null) return only;
        // The model number written in the section name, as whole words ("Item MAVS-150"), never a few letters inside a word.
        only = unique(lines, line -> normalized(line.model()).replace(" ", "").length() >= 3
                && contains(normalized(sectionName), normalized(line.model())));
        if (only != null) return only;
        only = unique(lines, line -> {
            List<String> nameWords = words(line.name());
            String name = String.join(" ", nameWords);
            // A section inside a longer product name only counts when it is most of that name, so a
            // product named after the whole tender ("X-ray Machine, Operation Theatre, ...") is not every section.
            return !name.isEmpty() && (contains(sectionText, name)
                    || (contains(name, sectionText) && section.size() * 2 >= nameWords.size()));
        });
        if (only != null) return only;
        only = unique(lines, line -> {
            List<String> name = words(line.name());
            if (name.size() < 2) return false;
            StringBuilder initials = new StringBuilder();
            for (String word : name) initials.append(word.charAt(0));
            return section.contains(initials.toString());
        });
        if (only != null) return only;

        Line best = null;
        double bestScore = 0;
        boolean tie = false;
        for (Line line : lines) {
            List<String> name = words(line.name());
            if (name.isEmpty()) continue;
            long shared = name.stream().distinct().filter(section::contains).count();
            double score = (double) shared / name.stream().distinct().count();
            if (score > bestScore) { bestScore = score; best = line; tie = false; }
            else if (score == bestScore && score > 0) tie = true;
        }
        return !tie && bestScore >= 0.6 ? best : null;
    }

    /** " (Qty: 50, Model No.: MDFU-19)" for a section heading, or "" when there is nothing to add. */
    public static String headingSuffix(Line line) {
        if (line == null) return "";
        List<String> parts = new ArrayList<>();
        if (line.quantity() != null) parts.add("Qty: " + line.quantity());
        if (!line.model().isEmpty()) parts.add("Model No.: " + line.model());
        return parts.isEmpty() ? "" : " (" + String.join(", ", parts) + ")";
    }

    /** For a section naming several products: " (Model No.: X for Solar Panel, Y for Dental Chair)". */
    public static String headingSuffix(List<Line> products) {
        if (products.isEmpty()) return "";
        if (products.size() == 1) return headingSuffix(products.get(0));
        List<String> parts = new ArrayList<>();
        for (Line line : products) if (!line.model().isEmpty()) parts.add(line.model() + " for " + line.name());
        return parts.isEmpty() ? "" : " (Model No.: " + String.join(", ", parts) + ")";
    }

    /** "Deep Freezer - Qty: 50 - Model No.: MDFU-19", one product per line in a document header. */
    public static String summary(Line line) {
        StringBuilder out = new StringBuilder(line.name());
        if (line.quantity() != null) out.append(" - Qty: ").append(line.quantity());
        if (!line.model().isEmpty()) out.append(" - Model No.: ").append(line.model());
        return out.toString();
    }

    private static Line unique(List<Line> lines, java.util.function.Predicate<Line> test) {
        Line found = null;
        for (Line line : lines) {
            if (!test.test(line)) continue;
            if (found != null) return null;
            found = line;
        }
        return found;
    }

    private static boolean contains(String text, String part) {
        return (" " + text + " ").contains(" " + part + " ");
    }

    private static String normalized(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    private static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        for (String word : normalized(text).split(" ")) {
            if (word.isEmpty() || FILLER_WORDS.contains(word)) continue;
            // Plural and singular count as the same word ("Refrigerators" / "Refrigerator").
            out.add(word.length() > 3 && word.endsWith("s") && !word.endsWith("ss") ? word.substring(0, word.length() - 1) : word);
        }
        return out;
    }
}
