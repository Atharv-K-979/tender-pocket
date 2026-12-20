package com.tenderpocket.services;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the "View Corrigendum" popup of a GeM bid. Every entry is a row with its own number ("span_4858066")
 * and "Modified On", followed by what changed: a new end date, a link to the corrigendum document, or other
 * text. The row under it, without a number, belongs to the same entry (the new opening date).
 */
public final class GemCorrigendumPage {

    /** One entry. Dates are "yyyy-MM-dd HH:mm:ss" in India time, as GeM shows them. */
    public record Entry(String gemId, String publishedAt, String endDate, String openingDate,
                        boolean autoExtension, String documentPath, String otherText) {}

    private static final String DATE = "(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}(?::\\d{2})?)";
    private static final Pattern ROW_ID = Pattern.compile("^span_(\\d+)$");
    private static final Pattern PUBLISHED = Pattern.compile(DATE);
    private static final Pattern END_DATE = Pattern.compile("(?i)bid extended to:?\\s*" + DATE);
    private static final Pattern OPENING_DATE = Pattern.compile("(?i)bid opening date:?\\s*" + DATE);
    private static final Pattern AUTOMATIC = Pattern.compile("(?i)\\(?\\s*auto extension\\s*\\)?");
    private static final Pattern NOTHING = Pattern.compile("(?i)no (details|corrigendum|records?)( details)?( are| is)? (available|found)");

    private GemCorrigendumPage() {}

    /**
     * The entries, newest first as GeM lists them; empty when the bid has no corrigendum. Null when this is not
     * GeM's answer (an error or a security check page), so that it is never taken for "no corrigendum".
     */
    public static List<Entry> read(String body) {
        if (body == null || body.isBlank()) return null;
        if (body.trim().equals("0")) return List.of();

        Document page = Jsoup.parse(body);
        Map<String, Row> rows = new LinkedHashMap<>();
        Row current = null;
        for (Element well : page.select("div.well")) {
            String id = null;
            Element head = null;
            for (Element span : well.select("span[id]")) {
                Matcher m = ROW_ID.matcher(span.id());
                if (m.matches()) { id = m.group(1); head = span; break; }
            }
            if (id != null) {
                Matcher published = PUBLISHED.matcher(head.text());
                if (!published.find()) return null;
                String at = seconds(published.group(1));
                current = rows.computeIfAbsent(id, x -> new Row(at));
                head.remove();
            }
            if (current != null) current.add(well);
        }
        if (rows.isEmpty()) return NOTHING.matcher(page.text()).find() ? List.of() : null;

        List<Entry> entries = new ArrayList<>();
        rows.forEach((id, row) -> entries.add(new Entry(id, row.publishedAt, row.endDate, row.openingDate,
                row.automatic, row.documentPath, row.other.isEmpty() ? null : String.join("\n", row.other))));
        return entries;
    }

    private static final class Row {
        private final String publishedAt;
        private String endDate, openingDate, documentPath;
        private boolean automatic;
        private final List<String> other = new ArrayList<>();

        private Row(String publishedAt) { this.publishedAt = publishedAt; }

        private void add(Element well) {
            Element link = well.selectFirst("a[href*=showcorrigendumpdf]");
            if (link != null) {
                documentPath = link.attr("href").trim();
                link.remove();
            }
            String text = well.text().replace('\u00a0', ' ');
            Matcher end = END_DATE.matcher(text);
            if (end.find()) { endDate = seconds(end.group(1)); text = end.replaceFirst(""); }
            Matcher opening = OPENING_DATE.matcher(text);
            if (opening.find()) { openingDate = seconds(opening.group(1)); text = opening.replaceFirst(""); }
            Matcher auto = AUTOMATIC.matcher(text);
            if (auto.find()) { automatic = true; text = auto.replaceAll(""); }
            // Whatever else GeM wrote is kept as it is, so that no kind of change is lost.
            String rest = text.replaceAll("\\s+", " ").trim();
            if (!rest.isEmpty()) other.add(rest);
        }
    }

    private static String seconds(String date) { return date.length() == 16 ? date + ":00" : date; }
}
