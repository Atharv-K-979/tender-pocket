package com.tenderpocket.utils;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The general tender checklist ("Tender Check List" sheet): the documents a bid usually needs. The Tender
 * Executive marks each one as attached (Yes) or not (No) before the MIS Team verifies the documents in
 * Step 5 Track B.
 *
 * The list is fixed. The same list, in the same order, is in frontend/src/lib/documentChecklist.ts;
 * TenderDocumentChecklistTest compares the two.
 *
 * A tender stores its answers as a JSON object of item key to "Yes" or "No" (tenders.document_checklist).
 */
public final class TenderDocumentChecklist {

    public static final String YES = "Yes";
    public static final String NO = "No";

    /** A document of the checklist. The key is stored with the answer and must not change once in use. */
    public record Item(String key, String name) {}

    public static final List<Item> ITEMS = List.of(
            new Item("experience", "Experience (Past supplies statement and PO copies)"),
            new Item("past_performance", "Past Performance (Installation reports / Performance satisfactory / Tax Invoice)"),
            new Item("turnover_statements", "CA certified Turnover statements last 3 years"),
            new Item("balance_sheet", "Balance sheet last 3 years"),
            new Item("profit_loss_statement", "Profit loss statement last 3 years"),
            new Item("trading_statement", "Trading statement last 3 years"),
            new Item("itr", "ITR last 3 years"),
            new Item("gst_registration", "GST Registration Certificate"),
            new Item("pan_card", "PAN Card"),
            new Item("solvency_certificate", "Solvency Certificate"),
            new Item("mandate_form", "Mandate form with cancelled cheque"),
            new Item("partnership_deed", "Partnership deed / COI (if applicable)"),
            new Item("power_of_attorney", "Power of Attorney"),
            new Item("msme_nsic", "MSME & NSIC"),
            new Item("gst_returns", "GSTR-3B / GSTR-1 (Last 3 months)"),
            new Item("bidder_information", "Bidder Information"),
            new Item("oem_declaration", "OEM / Manufacturer Declaration"),
            new Item("bid_form", "Bid form"),
            new Item("bid_security_declaration", "Bid Security Declaration Form"),
            new Item("terms_acceptance_declaration", "Declaration for Acceptance of Tender Terms and Conditions"),
            new Item("spare_parts_declaration", "Declaration for Availability of Spare Parts up to 10 Years"),
            new Item("warranty_undertaking", "Undertaking for warranty period"),
            new Item("price_declaration", "Price Declaration"),
            new Item("demonstration_declaration", "Declaration for Demonstration"),
            new Item("non_blacklisting_declaration", "Declaration for Non-Blacklisting / Debarring"),
            new Item("financial_standing_declaration", "Declaration for Financial Standing"),
            new Item("country_of_origin_declaration", "Declaration for Certificate of Country of Origin"),
            new Item("local_content_declaration", "Declaration for Certificate of Local content"),
            new Item("escalation_matrix", "Escalation matrix"),
            new Item("service_centre", "Service centre with proof"),
            new Item("non_blacklisting_affidavit", "Notarized Affidavit for Non-Blacklisting / Debarring"),
            new Item("not_under_liquidation", "Not under Liquidation and insolvency"),
            new Item("terms_acceptance", "Acceptance of Terms and conditions"),
            new Item("non_conviction_certificate", "Non conviction Certificate"),
            new Item("lowest_rate_quoted", "Lowest rate quoted"),
            new Item("other_specific_requirement", "Any Other Specific Requirement in Tender/Tender Format/Annexure"),
            new Item("technical_compliance_sheet", "Technical compliance data sheet"),
            new Item("catalogue_brochure", "Catalogue / Brochure"),
            new Item("quality_certificates", "Quality Certificates & Test reports"),
            new Item("emd_receipt", "EMD (Earnest Money Deposit) receipt"),
            new Item("emd_exemption_letter", "EMD (Earnest Money Deposit) Exemption letter"),
            new Item("signed_tender_document", "Signed copy of tender document"),
            new Item("others", "Others"));

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private TenderDocumentChecklist() {}

    /**
     * The answers stored on a tender, in list order: item key to "Yes" or "No". Keys that are not in the
     * list and values other than Yes and No are left out, so a damaged value reads as "not answered".
     */
    public static Map<String, String> answers(String stored) {
        Map<String, String> answers = new LinkedHashMap<>();
        if (stored == null || stored.isBlank()) return answers;
        Map<String, Object> raw;
        try {
            raw = MAPPER.readValue(stored, new TypeReference<Map<String, Object>>() {});
        } catch (Exception unreadable) {
            return answers;
        }
        if (raw == null) return answers;
        for (Item item : ITEMS) {
            Object value = raw.get(item.key());
            if (YES.equals(value) || NO.equals(value)) {
                answers.put(item.key(), (String) value);
            }
        }
        return answers;
    }

    /**
     * The value to store for answers sent by the screen: an object of item key to "Yes" or "No" (or the
     * same as JSON text). An item may be left out, or sent as null or "", while the checklist is being
     * filled.
     *
     * @throws IllegalArgumentException when a key is not in the list or a value is not Yes or No
     */
    public static String toStored(Object submitted) {
        Map<?, ?> raw;
        if (submitted == null) {
            raw = Map.of();
        } else if (submitted instanceof Map<?, ?> map) {
            raw = map;
        } else if (submitted instanceof String text) {
            if (text.isBlank()) {
                raw = Map.of();
            } else {
                try {
                    raw = MAPPER.readValue(text, new TypeReference<Map<String, Object>>() {});
                } catch (Exception e) {
                    throw new IllegalArgumentException("The document checklist could not be read.");
                }
            }
        } else {
            throw new IllegalArgumentException("The document checklist could not be read.");
        }

        Map<String, String> answers = new LinkedHashMap<>();
        for (Item item : ITEMS) {
            Object value = raw.get(item.key());
            if (value == null || "".equals(value)) continue;
            if (!YES.equals(value) && !NO.equals(value)) {
                throw new IllegalArgumentException("Choose Yes or No for \"" + item.name() + "\".");
            }
            answers.put(item.key(), (String) value);
        }
        for (Object key : raw.keySet()) {
            if (!answers.containsKey(key) && ITEMS.stream().noneMatch(item -> item.key().equals(key))) {
                throw new IllegalArgumentException("\"" + key + "\" is not a document of the checklist.");
            }
        }
        try {
            return MAPPER.writeValueAsString(answers);
        } catch (Exception e) {
            throw new IllegalArgumentException("The document checklist could not be saved.");
        }
    }

    /** Every document with the same answer ("Yes to all" / "No to all"), as stored on a tender. */
    public static String allAnswered(String answer) {
        Map<String, String> answers = new LinkedHashMap<>();
        for (Item item : ITEMS) answers.put(item.key(), answer);
        return toStored(answers);
    }

    /** The documents that have no answer yet, in list order. */
    public static List<String> unanswered(String stored) {
        Map<String, String> answers = answers(stored);
        List<String> names = new ArrayList<>();
        for (Item item : ITEMS) {
            if (!answers.containsKey(item.key())) names.add(item.name());
        }
        return names;
    }

    /** True when every document of the list is marked Yes or No. */
    public static boolean isComplete(String stored) {
        return answers(stored).size() == ITEMS.size();
    }

    /** For the activity log, for example "43 of 43 answered: 38 Yes, 5 No". */
    public static String summary(String stored) {
        Map<String, String> answers = answers(stored);
        long yes = answers.values().stream().filter(YES::equals).count();
        return String.format("%d of %d answered: %d Yes, %d No", answers.size(), ITEMS.size(), yes, answers.size() - yes);
    }

    /** What the MIS Team is told when it tries to approve the documents before the checklist is filled. */
    public static String notCompleteMessage(String stored) {
        int left = unanswered(stored).size();
        return "The Tender Executive has not completed the document checklist yet (" + left + " of " + ITEMS.size()
                + " documents not answered). The documents can be approved once it is filled.";
    }
}
