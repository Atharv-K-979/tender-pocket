package com.tenderpocket.services;

import com.tenderpocket.models.Tender;
import com.tenderpocket.models.TenderCorrigendum;
import com.tenderpocket.notifications.PendingWorkResolver;
import com.tenderpocket.utils.TenderDateSort;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The rules of a corrigendum that depend only on the tender, and how its changes are written. */
public final class CorrigendumRules {

    private static final DateTimeFormatter STORED = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH);

    private CorrigendumRules() {}

    /** MIS Team and Admin decide; every other team can ask them to reopen. */
    public static boolean mayDecide(String role) {
        return TenderCancelService.isApprover(role);
    }

    /**
     * Whether a waiting corrigendum is asked about now. Not while the tender is skipped or declined, not after
     * its result, and not for a tender nobody worked on whose end date has passed.
     */
    public static boolean isAsked(Tender t, Instant now) {
        if (TenderCancelService.isSkipped(t) || CorrectionRules.isClosed(t) || CorrectionRules.hasResult(t)) return false;
        return !PendingWorkResolver.assignedExecutive(t).isEmpty() || !isPast(t, now);
    }

    /** Why the tender cannot be reopened from step 1, or null when it can. A submitted bid can, until its end date. */
    public static String whyNotReopen(Tender t, Instant now) {
        if (TenderCancelService.isSkipped(t)) return "This tender is skipped.";
        if (CorrectionRules.hasResult(t)) return "The result of this tender is already recorded, so it can no longer be reopened.";
        if (CorrectionRules.isClosed(t)) return "This tender is closed, so it cannot be reopened.";
        if (isPast(t, now)) return "The end date of this tender has passed, so it can no longer be reopened.";
        return null;
    }

    static boolean isPast(Tender t, Instant now) {
        Instant due = CorrectionRules.dueAt(t);
        return due != null && !now.isBefore(due);
    }

    /**
     * Published on a day before the tender's start date, so the tender already includes it. The same day, or a
     * tender without a readable start date, does not count as earlier.
     */
    static boolean isBeforeStart(String publishedAt, Tender t) {
        long start = TenderDateSort.key(t.getStartDate());
        if (start == TenderDateSort.UNKNOWN) start = TenderDateSort.key(t.getPublishDate());
        long published = TenderDateSort.key(publishedAt);
        return start != TenderDateSort.UNKNOWN && published != TenderDateSort.UNKNOWN && day(published).isBefore(day(start));
    }

    private static LocalDate day(long key) {
        return Instant.ofEpochMilli(key).atZone(ZoneId.of("Asia/Kolkata")).toLocalDate();
    }

    /** The date is readable and later than the stored one (or nothing readable is stored). */
    static boolean isLater(String date, String stored) {
        long key = TenderDateSort.key(date);
        return key != TenderDateSort.UNKNOWN && key > TenderDateSort.key(stored);
    }

    /** What changed, one line each, as every page and log shows it. */
    public static List<String> changes(TenderCorrigendum c) {
        List<String> lines = new ArrayList<>();
        if (c.getNewEndDate() != null) {
            lines.add((c.isAutoExtension() ? "End date extended automatically by GeM" : "End date")
                    + (c.getOldEndDate() == null ? ": " : " from " + shown(c.getOldEndDate()) + " to ") + shown(c.getNewEndDate()));
        }
        if (c.getNewOpeningDate() != null) {
            lines.add("Bid opening date" + (c.getOldOpeningDate() == null ? ": " : " from " + shown(c.getOldOpeningDate()) + " to ")
                    + shown(c.getNewOpeningDate()));
        }
        if (c.hasDocument()) lines.add("Terms or specification changed: see the corrigendum document");
        if (c.getNote() != null) lines.addAll(c.getNote().lines().filter(l -> !l.isBlank()).toList());
        if (c.getGemQuantity() != null) lines.add("Quantity shown on GeM: " + c.getGemQuantity());
        return lines.isEmpty() ? List.of("The portal shows a corrigendum without details") : lines;
    }

    /** "2026-12-22 18:00:00" as "22 Dec 2026, 6:00 pm"; anything else as it is stored. */
    static String shown(String date) {
        try {
            return LocalDateTime.parse(date, STORED).format(SHOWN).replace("AM", "am").replace("PM", "pm");
        } catch (RuntimeException e) {
            return date;
        }
    }
}
