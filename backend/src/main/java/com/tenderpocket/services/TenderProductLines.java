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
            "item", "items", "technical", "specification", "specifications", "schedule", "no", "type", "unit", "units",
            "in", "on", "at", "by", "from", "as", "per", "or", "under", "is", "are", "be", "its", "their", "all");

    public record Line(String name, Integer quantity, String modelNumber) {
        public String model() { return modelNumber == null ? "" : modelNumber.trim(); }
        public String quantityText() { return quantity == null ? "" : String.valueOf(quantity); }
    }

    /** Words that do not tell products apart: versions, numbers and quantity notes ("(V2)", "(Q2)", "50 Nos"). */
    private static boolean isNoteWord(String word) {
        return word.matches("\\d+(?:\\.\\d+)?|[vq]\\d+|no|nos|qty|quantity|set|unit|pc|pcs|piece|each|lot");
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
     * product. With several, the section must clearly be one product (see {@link #assign}); otherwise
     * null, so a wrong model number is never printed.
     */
    public static Line forSection(List<Line> lines, String sectionName) {
        if (lines.isEmpty()) return null;
        if (lines.size() == 1) return lines.get(0);
        List<Line> products = productsInSection(lines, sectionName);
        return products.size() == 1 ? products.get(0) : null;
    }

    /**
     * Which of the MIS Team's products each section of a specification is about, so each section heading
     * shows its own product's model number. A section is a product when the names are the same apart from
     * versions and quantity notes, when it carries the product's model number or short form ("ILR"); a
     * section naming several products ("Solar Panel (1) and Dental Chair (7)") is each of them. A looser
     * match, where one name has extra words ("Deep Freezer (Large)" for "Deep Freezer"), counts only when
     * it is one to one in the whole document: no other section is that product and that section could be
     * no other product. Anything else (for example "Warranty") is left without a product, so a model
     * number is never shown on the wrong section.
     */
    public static Map<String, List<Line>> assign(List<Line> lines, List<String> sectionNames) {
        Map<String, List<Line>> out = new LinkedHashMap<>();
        if (sectionNames == null) return out;
        Set<Line> taken = new HashSet<>();
        List<String> pending = new ArrayList<>();
        for (String section : sectionNames) {
            if (section == null || out.containsKey(section)) continue;
            List<Line> strict = strictProducts(lines, section);
            out.put(section, strict);
            if (strict.isEmpty()) pending.add(section);
            taken.addAll(strict);
        }
        Map<String, List<Line>> candidates = new LinkedHashMap<>();
        Map<Line, Set<String>> claimedBy = new HashMap<>();
        for (String section : pending) {
            List<Line> possible = lines.stream().filter(line -> !taken.contains(line) && looseMatch(line, section)).toList();
            candidates.put(section, possible);
            for (Line line : possible) claimedBy.computeIfAbsent(line, ignored -> new HashSet<>()).add(key(section));
        }
        candidates.forEach((section, possible) -> {
            if (possible.size() == 1 && claimedBy.get(possible.get(0)).size() == 1) out.put(section, List.of(possible.get(0)));
        });
        return out;
    }

    /** The listed products a section is about, as {@link #assign} decides for that section alone. */
    public static List<Line> productsInSection(List<Line> lines, String sectionName) {
        return assign(lines, sectionName == null ? List.of() : List.of(sectionName)).getOrDefault(sectionName, List.of());
    }

    private static List<Line> strictProducts(List<Line> lines, String sectionName) {
        Line single = match(lines, sectionName);
        if (single != null) return List.of(single);
        if (sectionName == null) return List.of();
        List<String> parts = parts(cleanSectionName(sectionName));
        if (parts.size() < 2) return List.of();
        List<Line> named = new ArrayList<>();
        for (String part : parts) {
            Line line = match(lines, part);
            if (line == null) return List.of();
            if (!named.contains(line)) named.add(line);
        }
        return named.size() > 1 ? named : List.of();
    }

    /** One name is the other with extra words ("Deep Freezer (Large)" and "Deep Freezer"). */
    private static boolean looseMatch(Line line, String sectionName) {
        Set<String> name = meaningful(line.name());
        Set<String> section = meaningful(sectionName);
        if (name.isEmpty() || section.isEmpty()) return false;
        if (section.containsAll(name) || name.containsAll(section)) return true;
        // Initials with extra words ("ILR Large" for "Ice-Lined Refrigerator").
        List<String> words = new ArrayList<>(name);
        for (int k = 2; k <= words.size(); k++) {
            StringBuilder initials = new StringBuilder();
            for (String word : words.subList(0, k)) initials.append(word.charAt(0));
            if (section.contains(initials.toString()) && section.containsAll(words.subList(k, words.size()))) return true;
        }
        return false;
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

    /**
     * The one listed product a section is, or null when it is not clear. Names count as the same when
     * they have the same words apart from versions and quantity notes; a section that is only part of a
     * name ("X-Ray Machine" for "Dental X-Ray Machine") is not that product here.
     */
    private static Line match(List<Line> lines, String rawSectionName) {
        if (lines.isEmpty() || rawSectionName == null || rawSectionName.isBlank()) return null;
        String sectionName = cleanSectionName(rawSectionName);
        String sectionKey = key(sectionName);
        if (sectionKey.isEmpty()) return null;

        Line only = unique(lines, line -> key(line.name()).equals(sectionKey));
        if (only != null) return only;
        // The model number written in the section name, as whole words ("Item MAVS-150"), never a few letters inside a word.
        only = unique(lines, line -> normalized(line.model()).replace(" ", "").length() >= 3
                && contains(normalized(sectionName), normalized(line.model())));
        if (only != null) return only;
        Set<String> section = meaningful(sectionName);
        if (!section.isEmpty()) {
            only = unique(lines, line -> meaningful(line.name()).equals(section));
            if (only != null) return only;
        }
        // Initials written in the section ("ILR Large" for "Ice Lined Refrigerator (Large)"): the initials stand
        // for the first words of the name, and the section's other words are the rest of the name.
        List<String> sectionWords = words(sectionName).stream()
                .filter(word -> !isNoteWord(word)).toList();
        return unique(lines, line -> {
            List<String> name = new ArrayList<>(meaningful(line.name()));
            for (int k = 2; k <= name.size(); k++) {
                StringBuilder initials = new StringBuilder();
                for (String word : name.subList(0, k)) initials.append(word.charAt(0));
                if (!sectionWords.contains(initials.toString())) continue;
                Set<String> rest = new HashSet<>(name.subList(k, name.size()));
                Set<String> others = new HashSet<>(sectionWords);
                others.remove(initials.toString());
                if (rest.equals(others)) return true;
            }
            return false;
        });
    }

    /** The words that tell a product apart, without versions and quantity notes. */
    private static Set<String> meaningful(String name) {
        Set<String> out = new LinkedHashSet<>();
        for (String word : words(cleanSectionName(name))) {
            if (!isNoteWord(word)) out.add(word);
        }
        return out;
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
