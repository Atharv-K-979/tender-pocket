package com.tenderpocket.services;

import com.tenderpocket.cache.DataVersion;
import com.tenderpocket.config.WorkflowPermissions;
import com.tenderpocket.models.ActivityLog;
import com.tenderpocket.models.Tender;
import com.tenderpocket.models.TenderCorrigendum;
import com.tenderpocket.models.TenderCorrigendumCheck;
import com.tenderpocket.models.TenderCorrigendumRequest;
import com.tenderpocket.models.TenderRecheck;
import com.tenderpocket.notifications.PendingWorkResolver;
import com.tenderpocket.repositories.ActivityLogRepository;
import com.tenderpocket.repositories.TenderCorrigendumCheckRepository;
import com.tenderpocket.repositories.TenderCorrigendumRepository;
import com.tenderpocket.repositories.TenderCorrigendumRequestRepository;
import com.tenderpocket.repositories.TenderRepository;
import com.tenderpocket.services.TenderCorrectionService.CorrectionException;
import com.tenderpocket.utils.TenderDateSort;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.stream.Collectors;

/**
 * A corrigendum of a tender, from its arrival to the decision. It is read from GeM or added by hand; the new
 * end and opening date go to the tender at once. Then MIS Team or Admin choose "Reopen from step 1" (every
 * finished step is checked again in order, with everything the teams entered still there) or "Continue
 * without change". Until then the bid cannot be submitted. Other teams can ask them to reopen.
 */
@Service
public class TenderCorrigendumService {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter STORED = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MAX_TEXT = 1000;
    /** Files a portal may publish a corrigendum as. */
    private static final Set<String> FILE_TYPES = Set.of("pdf", "doc", "docx", "xls", "xlsx", "jpg", "jpeg", "png", "zip");

    @Autowired private TenderRepository tenderRepository;
    @Autowired private TenderCorrigendumRepository corrigendumRepository;
    @Autowired private TenderCorrigendumRequestRepository requestRepository;
    @Autowired private TenderCorrigendumCheckRepository checkRepository;
    @Autowired private TenderCorrectionService correctionService;
    @Autowired private ActivityLogRepository activityLogRepository;
    @Autowired private ObjectStorageService storageService;

    @PersistenceContext
    private EntityManager entityManager;

    // ── What the pages are told ──────────────────────────────────────────────

    /** The Corrigendum section, the popup and the request of one tender, for this caller. */
    @Transactional(readOnly = true)
    public Map<String, Object> view(String tenderId, String role, String username) {
        Tender t = tenderRepository.findById(tenderId).orElseThrow(() -> new CorrectionException(404, "Tender not found."));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        // A skipped tender shows nothing until Admin brings it back.
        boolean skipped = TenderCancelService.isSkipped(t);
        Instant now = Instant.now();
        List<TenderCorrigendum> all = skipped ? List.of() : corrigendumRepository.findByTenderIdOrderByPublishedAtDescIdDesc(tenderId);
        TenderCorrigendumRequest request = skipped ? null : pendingRequest(tenderId);
        boolean waiting = all.stream().anyMatch(TenderCorrigendum::isWaiting);
        boolean asked = CorrigendumRules.isAsked(t, now);
        boolean decides = CorrigendumRules.mayDecide(role);
        String whyNot = CorrigendumRules.whyNotReopen(t, now);

        Map<Long, List<TenderRecheck>> checks = all.isEmpty() ? Map.of() : correctionService.checksAfterCorrigenda(tenderId);
        out.put("corrigenda", all.stream().map(c -> {
            Map<String, Object> m = describe(c);
            // Shown once per decision, with its newest corrigendum.
            boolean first = c.getId().equals(c.getDecisionId());
            m.put("checks", first ? checks.getOrDefault(c.getId(), List.of()).stream().map(TenderCorrigendumService::describeCheck).toList() : List.of());
            return m;
        }).toList());
        out.put("waiting", waiting && asked);
        out.put("request", request == null ? null : describe(request));
        out.put("canDecide", decides && asked && (waiting || request != null));
        out.put("whyNotReopen", whyNot);
        // "Continue" can still be turned into a reopen, as long as nobody reopened it for the newest corrigendum.
        out.put("canReopenLater", decides && asked && whyNot == null && !waiting && request == null
                && newestAsked(all).map(c -> TenderCorrigendum.CONTINUED.equals(c.getStatus())).orElse(false));
        out.put("canRequest", !decides && asked && whyNot == null && request == null && mayBeRequested(all)
                && TenderCancelService.mayRequest(t, role, username));
        out.put("canAdd", decides && !skipped);
        Instant due = CorrectionRules.dueAt(t);
        out.put("dueAt", due == null ? null : due.toString());
        out.put("filed", CorrectionRules.isFiled(t));
        out.put("bidQuantity", t.getBidQty());
        out.put("lastCheckedAt", checkRepository.findById(tenderId).map(c -> iso(c.getCheckedAt())).orElse(null));
        return out;
    }

    /** One corrigendum, for the pages. */
    static Map<String, Object> describe(TenderCorrigendum c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("source", c.getSource());
        m.put("publishedAt", c.getPublishedAt());
        m.put("changes", CorrigendumRules.changes(c));
        m.put("document", c.getFileName() == null ? null : "/documents/" + c.getTenderId() + "/" + c.getFileName());
        m.put("documentUrl", c.getFileName() == null ? c.getFileUrl() : null);
        m.put("addedBy", c.getAddedBy());
        m.put("foundAt", iso(c.getFoundAt()));
        m.put("status", c.getStatus());
        m.put("decidedBy", c.getDecidedBy());
        m.put("decidedRole", c.getDecidedRole());
        m.put("decidedAt", iso(c.getDecidedAt()));
        return m;
    }

    private static Map<String, Object> describeCheck(TenderRecheck r) {
        Map<String, Object> m = new LinkedHashMap<>();
        CorrectionStep step = CorrectionStep.of(r.getStep());
        m.put("label", step == null ? r.getStep() : step.getLabel());
        m.put("status", r.getStatus());
        m.put("closedBy", r.getClosedBy());
        m.put("closedAt", iso(r.getClosedAt()));
        return m;
    }

    private static Map<String, Object> describe(TenderCorrigendumRequest r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("reason", r.getReason());
        m.put("requestedBy", r.getRequestedBy());
        m.put("requestedRole", r.getRequestedRole());
        m.put("requestedAt", iso(r.getRequestedAt()));
        return m;
    }

    /**
     * The tenders whose corrigendum waits for a decision, for the Approvals Center: those somebody works on, and
     * those another team asked to reopen. Empty for everyone but MIS Team and Admin.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> waitingForDecision(String role) {
        if (!CorrigendumRules.mayDecide(role)) return List.of();
        Map<String, List<TenderCorrigendum>> waiting = corrigendumRepository.findWaitingOfAssignedTenders().stream()
                .collect(Collectors.groupingBy(TenderCorrigendum::getTenderId, LinkedHashMap::new, Collectors.toList()));
        Map<String, TenderCorrigendumRequest> requests = new LinkedHashMap<>();
        requestRepository.findByStatusOrderByIdDesc(TenderCorrigendumRequest.PENDING).forEach(r -> requests.putIfAbsent(r.getTenderId(), r));
        Set<String> ids = new LinkedHashSet<>(requests.keySet());
        ids.addAll(waiting.keySet());
        if (ids.isEmpty()) return List.of();

        Map<String, Tender> tenders = tenderRepository.findAllById(ids).stream().collect(Collectors.toMap(Tender::getId, t -> t));
        Instant now = Instant.now();
        List<Map<String, Object>> out = new ArrayList<>();
        for (String id : ids) {
            Tender t = tenders.get(id);
            TenderCorrigendumRequest request = requests.get(id);
            if (t == null || !CorrigendumRules.isAsked(t, now)) continue;
            if (request == null && PendingWorkResolver.assignedExecutive(t).isEmpty()) continue;
            List<TenderCorrigendum> shown = waiting.get(id);
            // A request made after "Continue without change": nothing waits, so the newest corrigendum is shown.
            if (shown == null) shown = newestAsked(corrigendumRepository.findByTenderIdOrderByPublishedAtDescIdDesc(id)).stream().toList();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("tenderId", id);
            m.put("tenderTitle", t.getProductNameAsPerTender() != null && !t.getProductNameAsPerTender().isBlank()
                    ? t.getProductNameAsPerTender() : t.getTitle());
            m.put("tenderRefNo", t.getRefNo());
            m.put("tenderAuthority", t.getAuthority());
            m.put("executive", PendingWorkResolver.assignedExecutive(t));
            Instant due = CorrectionRules.dueAt(t);
            m.put("dueAt", due == null ? null : due.toString());
            m.put("filed", CorrectionRules.isFiled(t));
            m.put("corrigenda", shown.stream().map(TenderCorrigendumService::describe).toList());
            m.put("request", request == null ? null : describe(request));
            m.put("whyNotReopen", CorrigendumRules.whyNotReopen(t, now));
            out.add(m);
        }
        return out;
    }

    // ── The decision ─────────────────────────────────────────────────────────

    /**
     * "Reopen from step 1" or "Continue without change". It answers the corrigenda the user saw; one that
     * arrived in the meantime is asked about again. Answering also answers a waiting request of another team.
     */
    @Transactional
    public String decide(String tenderId, boolean reopen, List<Long> seenIds, String role, String username) {
        if (!CorrigendumRules.mayDecide(role)) throw new CorrectionException(403, "Only MIS Team or Admin can decide this.");
        Tender t = lockTender(tenderId);
        requireNotSkipped(t);
        List<TenderCorrigendum> seen = corrigendumRepository.findByTenderIdOrderByPublishedAtDescIdDesc(tenderId).stream()
                .filter(c -> seenIds != null && seenIds.contains(c.getId())).toList();
        TenderCorrigendumRequest request = pendingRequest(tenderId);

        List<TenderCorrigendum> answered = seen.stream().filter(TenderCorrigendum::isWaiting).toList();
        if (answered.isEmpty() && (reopen || request != null)) {
            // Nothing waits any more: a request answered later, or "Continue" turned into a reopen.
            answered = seen.stream().filter(c -> TenderCorrigendum.CONTINUED.equals(c.getStatus())).toList();
        }
        if (answered.isEmpty()) {
            String by = seen.isEmpty() ? null : seen.get(0).getDecidedBy();
            throw new CorrectionException(409, by == null ? "This corrigendum was already answered. Please look at the tender again."
                    : "This corrigendum was already answered by " + by + ".");
        }
        String whyNot = reopen ? CorrigendumRules.whyNotReopen(t, Instant.now()) : null;
        if (whyNot != null) throw new CorrectionException(409, whyNot);

        LocalDateTime now = LocalDateTime.now();
        Long decisionId = answered.get(0).getId();
        for (TenderCorrigendum c : answered) {
            if (!reopen && !c.isWaiting()) continue;
            c.setStatus(reopen ? TenderCorrigendum.REOPENED : TenderCorrigendum.CONTINUED);
            c.setDecidedBy(username);
            c.setDecidedRole(WorkflowPermissions.canonicalRole(role));
            c.setDecidedAt(now);
            c.setDecisionId(decisionId);
            corrigendumRepository.save(c);
        }
        if (request != null) {
            request.setStatus(reopen ? TenderCorrigendumRequest.APPROVED : TenderCorrigendumRequest.REJECTED);
            request.setAnsweredBy(username);
            request.setAnsweredAt(now);
            requestRepository.save(request);
        }
        List<CorrectionStep> steps = reopen ? correctionService.checkAllAgain(t, decisionId) : List.of();
        refreshTenderMark(t);

        String asked = request == null ? "" : " Asked by " + request.getRequestedBy() + ".";
        if (!reopen) {
            log(username, role, "Continued After Corrigendum", tenderId, "Corrigendum looked at: continue without change." + asked);
            return "Continued without change. Final submission is open again as usual.";
        }
        log(username, role, "Reopened From Step 1", tenderId, "Corrigendum: reopened from step 1. "
                + (steps.isEmpty() ? "No step was finished yet." : "To check again: "
                + steps.stream().map(CorrectionStep::getLabel).collect(Collectors.joining(", ")) + ".") + asked);
        return steps.isEmpty() ? "No step is finished yet, so the tender goes on from step 1 as usual."
                : "The tender is reopened from step 1. Everything the teams entered is still there.";
    }

    /** Another team asks MIS Team and Admin to reopen the tender from step 1. */
    @Transactional
    public void request(String tenderId, String reason, String role, String username) {
        String text = clean(reason);
        if (text.isEmpty()) throw new CorrectionException(400, "Please write why the tender should be reopened.");
        Tender t = lockTender(tenderId);
        requireNotSkipped(t);
        if (CorrigendumRules.mayDecide(role)) throw new CorrectionException(400, "You can reopen the tender yourself.");
        if (!TenderCancelService.mayRequest(t, role, username)) {
            throw new CorrectionException(403, "Only the executive assigned to this tender can ask to reopen it.");
        }
        if (!mayBeRequested(corrigendumRepository.findByTenderIdOrderByPublishedAtDescIdDesc(tenderId))) {
            throw new CorrectionException(409, "This tender has no corrigendum to reopen it for.");
        }
        Instant now = Instant.now();
        String whyNot = CorrigendumRules.whyNotReopen(t, now);
        if (whyNot != null) throw new CorrectionException(409, whyNot);
        if (pendingRequest(tenderId) != null) {
            throw new CorrectionException(409, "A request to reopen this tender is already waiting for MIS Team or Admin.");
        }
        TenderCorrigendumRequest r = new TenderCorrigendumRequest();
        r.setTenderId(tenderId);
        r.setReason(text);
        r.setRequestedBy(username);
        r.setRequestedRole(WorkflowPermissions.canonicalRole(role));
        requestRepository.save(r);
        DataVersion.tenderChangedAfterCommit(tenderId);
        log(username, role, "Requested Reopen From Step 1", tenderId, "Corrigendum: asked MIS Team / Admin to reopen. Reason: " + text);
    }

    /** Asked for the newest corrigendum, unless the tender was already reopened for it. */
    private static boolean mayBeRequested(List<TenderCorrigendum> newestFirst) {
        return newestAsked(newestFirst).map(c -> !TenderCorrigendum.REOPENED.equals(c.getStatus())).orElse(false);
    }

    /** The newest corrigendum somebody is or was asked about. */
    private static Optional<TenderCorrigendum> newestAsked(List<TenderCorrigendum> newestFirst) {
        return newestFirst.stream().filter(c -> !c.isEarlier()).findFirst();
    }

    // ── Added by hand ────────────────────────────────────────────────────────

    /** A corrigendum MIS Team or Admin typed in, for other portals or when GeM could not be read. */
    @Transactional
    public TenderCorrigendum add(String tenderId, String published, String endDate, String openingDate, String note,
                                 String fileName, byte[] file, String contentType, String role, String username) {
        if (!CorrigendumRules.mayDecide(role)) throw new CorrectionException(403, "Only MIS Team or Admin can add a corrigendum.");
        LocalDate day = published == null || published.isBlank() ? LocalDate.now(IST) : date(published, "corrigendum date").toLocalDate();
        if (day.isAfter(LocalDate.now(IST))) throw new CorrectionException(400, "The corrigendum date cannot be in the future.");
        LocalDateTime end = endDate == null || endDate.isBlank() ? null : date(endDate, "new end date");
        LocalDateTime opening = openingDate == null || openingDate.isBlank() ? null : date(openingDate, "new opening date");
        if (end != null && end.toLocalDate().isBefore(day)) {
            throw new CorrectionException(400, "The new end date is before the corrigendum date.");
        }
        if (end != null && opening != null && opening.isBefore(end)) {
            throw new CorrectionException(400, "The bid opening date is before the new end date.");
        }
        String text = clean(note);
        boolean hasFile = file != null && file.length > 0;
        if (end == null && opening == null && text.isEmpty() && !hasFile) {
            throw new CorrectionException(400, "Add the corrigendum document, a new date, or write what changed.");
        }
        String type = "";
        if (hasFile) {
            int dot = fileName == null ? -1 : fileName.lastIndexOf('.');
            type = dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (!FILE_TYPES.contains(type)) {
                throw new CorrectionException(400, "This file type is not allowed. Allowed: PDF, Word, Excel, JPG, PNG, ZIP.");
            }
            if ("pdf".equals(type) && !isPdf(file)) throw new CorrectionException(400, "This file is not a readable PDF.");
        }

        Tender t = lockTender(tenderId);
        requireNotSkipped(t);
        TenderCorrigendum c = new TenderCorrigendum();
        c.setTenderId(tenderId);
        c.setSource(TenderCorrigendum.MANUAL);
        c.setPublishedAt(day.atTime(LocalTime.MIDNIGHT).format(STORED));
        c.setAddedBy(username);
        c.setNote(text.isEmpty() ? null : text);
        if (end != null) {
            c.setNewEndDate(end.format(STORED));
            c.setOldEndDate(storedDate(t.getDueDate()));
            t.setDueDate(c.getNewEndDate());
        }
        if (opening != null) {
            c.setNewOpeningDate(opening.format(STORED));
            c.setOldOpeningDate(storedDate(t.getOpeningDate()));
            t.setOpeningDate(c.getNewOpeningDate());
        }
        c = corrigendumRepository.save(c);
        if (hasFile) {
            c.setFileHash(hash(file));
            c.setFileName("Corrigendum_added_" + c.getId() + "." + type);
            store(tenderId, c.getFileName(), file, contentType);
            corrigendumRepository.save(c);
        }
        arrived(t);
        log(username, role, "Added Corrigendum", tenderId, String.join("; ", CorrigendumRules.changes(c)) + ".");
        return c;
    }

    // ── Read from GeM ────────────────────────────────────────────────────────

    /** A downloaded corrigendum document. */
    public record Download(byte[] bytes) {}

    /** GeM numbers of the entries already stored, with true when nothing of them is missing. */
    @Transactional(readOnly = true)
    public Map<String, Boolean> knownOnGem(String tenderId) {
        Map<String, Boolean> known = new HashMap<>();
        for (TenderCorrigendum c : corrigendumRepository.findByTenderIdOrderByPublishedAtDescIdDesc(tenderId)) {
            if (c.getGemId() != null) known.put(c.getGemId(), c.getFileUrl() == null || c.getFileName() != null);
        }
        return known;
    }

    /**
     * Stores the entries GeM shows that are not stored yet, and documents that could not be downloaded before.
     *
     * @param entries   as GeM lists them, newest first
     * @param documents downloaded documents by GeM number; one that is missing is tried again next time
     * @param quantity  the bid quantity GeM shows now, or null when not known
     * @return the number of new corrigenda
     */
    @Transactional
    public int recordFromGem(String tenderId, List<GemCorrigendumPage.Entry> entries, Map<String, Download> documents,
                             Integer quantity, String gemBaseUrl) {
        Tender t = lockTender(tenderId);
        List<TenderCorrigendum> stored = corrigendumRepository.findByTenderIdOrderByPublishedAtDescIdDesc(tenderId);
        Map<String, TenderCorrigendum> byGemId = new HashMap<>();
        stored.stream().filter(c -> c.getGemId() != null).forEach(c -> byGemId.put(c.getGemId(), c));

        List<GemCorrigendumPage.Entry> oldestFirst = new ArrayList<>(entries);
        oldestFirst.sort(Comparator.comparing(GemCorrigendumPage.Entry::publishedAt)
                .thenComparing(e -> e.gemId().length()).thenComparing(GemCorrigendumPage.Entry::gemId));

        // What the dates were before each entry: known from the tender, as long as it still had the earlier date.
        String end = beforeFirst(t.getDueDate(), oldestFirst.stream().map(GemCorrigendumPage.Entry::endDate).toList());
        String opening = beforeFirst(t.getOpeningDate(), oldestFirst.stream().map(GemCorrigendumPage.Entry::openingDate).toList());
        List<TenderCorrigendum> added = new ArrayList<>();
        for (GemCorrigendumPage.Entry e : oldestFirst) {
            TenderCorrigendum known = byGemId.get(e.gemId());
            Download document = documents.get(e.gemId());
            if (known != null) {
                if (known.getFileName() == null && document != null) {
                    attach(known, document);
                    corrigendumRepository.save(known);
                    DataVersion.tenderChangedAfterCommit(tenderId);
                }
            } else {
                TenderCorrigendum c = new TenderCorrigendum();
                c.setTenderId(tenderId);
                c.setGemId(e.gemId());
                c.setPublishedAt(e.publishedAt());
                c.setAutoExtension(e.autoExtension());
                c.setNote(e.otherText());
                c.setNewEndDate(e.endDate());
                c.setOldEndDate(e.endDate() == null ? null : end);
                c.setNewOpeningDate(e.openingDate());
                c.setOldOpeningDate(e.openingDate() == null ? null : opening);
                if (e.documentPath() != null) {
                    c.setFileUrl(e.documentPath().startsWith("http") ? e.documentPath() : gemBaseUrl + e.documentPath());
                    if (document != null) attach(c, document);
                }
                if (CorrigendumRules.isBeforeStart(e.publishedAt(), t)) c.setStatus(TenderCorrigendum.EARLIER);
                else alreadyAddedByHand(c, stored);
                added.add(corrigendumRepository.save(c));
            }
            if (e.endDate() != null) end = e.endDate();
            if (e.openingDate() != null) opening = e.openingDate();
        }
        if (added.isEmpty()) return 0;

        TenderCorrigendum newest = added.get(added.size() - 1);
        if (quantity != null && t.getBidQty() != null && !quantity.equals(t.getBidQty())) {
            newest.setGemQuantity(quantity);
            corrigendumRepository.save(newest);
        }
        // "Bid extended to" only ever moves a date forward: an earlier one is older than what the tender has.
        TenderCorrigendum dated = last(added, TenderCorrigendum::getNewEndDate);
        if (dated != null && CorrigendumRules.isLater(dated.getNewEndDate(), t.getDueDate())) t.setDueDate(dated.getNewEndDate());
        dated = last(added, TenderCorrigendum::getNewOpeningDate);
        if (dated != null && CorrigendumRules.isLater(dated.getNewOpeningDate(), t.getOpeningDate())) t.setOpeningDate(dated.getNewOpeningDate());

        arrived(t);
        log("GeM Sync", "System", "Corrigendum Found", tenderId, (added.size() == 1 ? "" : added.size() + " corrigenda. Newest: ")
                + String.join("; ", CorrigendumRules.changes(newest)) + ".");
        return added.size();
    }

    /** Notes that the tender was looked up on GeM now, and whether GeM answered. */
    @Transactional
    public void markChecked(String tenderId, boolean answered) {
        TenderCorrigendumCheck check = checkRepository.findById(tenderId).orElseGet(() -> new TenderCorrigendumCheck(tenderId));
        check.setTriedAt(LocalDateTime.now());
        if (answered) check.setCheckedAt(check.getTriedAt());
        checkRepository.save(check);
    }

    /**
     * MIS Team already added this one by hand (the same document, or the same new end date): it gets the same
     * answer, so nobody is asked twice.
     */
    private static void alreadyAddedByHand(TenderCorrigendum c, List<TenderCorrigendum> stored) {
        for (TenderCorrigendum manual : stored) {
            if (!TenderCorrigendum.MANUAL.equals(manual.getSource()) || manual.isWaiting()) continue;
            boolean same = c.getFileHash() != null ? c.getFileHash().equals(manual.getFileHash())
                    : !c.hasDocument() && c.getNewEndDate() != null && sameMinute(c.getNewEndDate(), manual.getNewEndDate());
            if (same) {
                c.setStatus(manual.getStatus());
                c.setDecidedBy(manual.getDecidedBy());
                c.setDecidedRole(manual.getDecidedRole());
                c.setDecidedAt(manual.getDecidedAt());
                c.setDecisionId(manual.getDecisionId());
                return;
            }
        }
    }

    private static boolean sameMinute(String a, String b) {
        return b != null && a.length() >= 16 && b.length() >= 16 && a.substring(0, 16).equals(b.substring(0, 16));
    }

    /** The stored date, unless it already includes one of these extensions; then the earlier one is not known. */
    private static String beforeFirst(String stored, List<String> newDates) {
        long key = TenderDateSort.key(stored);
        if (key == TenderDateSort.UNKNOWN) return null;
        for (String date : newDates) {
            if (date != null) return TenderDateSort.key(date) > key ? storedDate(stored) : null;
        }
        return null;
    }

    private static TenderCorrigendum last(List<TenderCorrigendum> oldestFirst, java.util.function.Function<TenderCorrigendum, String> date) {
        TenderCorrigendum found = null;
        for (TenderCorrigendum c : oldestFirst) if (date.apply(c) != null) found = c;
        return found;
    }

    private void attach(TenderCorrigendum c, Download document) {
        String name = "Corrigendum_" + c.getGemId() + ".pdf";
        store(c.getTenderId(), name, document.bytes(), "application/pdf");
        c.setFileName(name);
        c.setFileHash(hash(document.bytes()));
    }

    // ── Storage helpers ──────────────────────────────────────────────────────

    @Transactional
    public void deleteFor(String tenderId) {
        corrigendumRepository.deleteByTenderId(tenderId);
        requestRepository.deleteByTenderId(tenderId);
        checkRepository.deleteById(tenderId);
    }

    /** A corrigendum came in: flagged for the lists, and the dates changed on the tender are saved. */
    private void arrived(Tender t) {
        t.setCorrigendumRemark("Yes");
        tenderRepository.save(t);
        refreshTenderMark(t);
    }

    /**
     * Keeps tenders.corrigendum_state for the lists, the stepper and the daily mail. The column is written only
     * here: an ordinary save of a tender leaves it alone.
     */
    private void refreshTenderMark(Tender t) {
        entityManager.flush();
        boolean waiting = corrigendumRepository.existsByTenderIdAndStatus(t.getId(), TenderCorrigendum.WAITING);
        entityManager.createNativeQuery(waiting ? "UPDATE tenders SET corrigendum_state = 'WAITING' WHERE id = :id"
                : "UPDATE tenders SET corrigendum_state = NULL WHERE id = :id").setParameter("id", t.getId()).executeUpdate();
        t.setCorrigendumState(waiting ? TenderCorrigendum.WAITING : null);
        DataVersion.tenderChangedAfterCommit(t.getId());
    }

    private TenderCorrigendumRequest pendingRequest(String tenderId) {
        return requestRepository.findByTenderIdOrderByIdDesc(tenderId).stream()
                .filter(r -> TenderCorrigendumRequest.PENDING.equals(r.getStatus())).findFirst().orElse(null);
    }

    /** Every change locks the tender row first, so two people never answer the same corrigendum at once. */
    private Tender lockTender(String tenderId) {
        Tender t = tenderId == null ? null : entityManager.find(Tender.class, tenderId, LockModeType.PESSIMISTIC_WRITE);
        if (t == null) throw new CorrectionException(404, "Tender not found.");
        return t;
    }

    private static void requireNotSkipped(Tender t) {
        if (TenderCancelService.isSkipped(t)) throw new CorrectionException(409, "This tender is skipped.");
    }

    private void store(String tenderId, String fileName, byte[] bytes, String contentType) {
        storageService.upload("tenders/" + tenderId + "/" + fileName, bytes,
                contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType);
    }

    static boolean isPdf(byte[] bytes) {
        // The header may follow a few other bytes; readers accept it within the first 1024.
        return bytes != null && new String(bytes, 0, Math.min(bytes.length, 1024), java.nio.charset.StandardCharsets.ISO_8859_1).contains("%PDF-");
    }

    private static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** "2026-12-22", "2026-12-22T18:00" or "2026-12-22 18:00:00"; a date alone means the end of that day. */
    private static LocalDateTime date(String text, String name) {
        String s = text.trim().replace(' ', 'T');
        try {
            return s.length() == 10 ? LocalDate.parse(s).atTime(23, 59) : LocalDateTime.parse(s);
        } catch (DateTimeParseException e) {
            throw new CorrectionException(400, "Enter a valid " + name + ".");
        }
    }

    private static String storedDate(String date) {
        return TenderDateSort.key(date) == TenderDateSort.UNKNOWN || date.length() > 30 ? null : date.trim();
    }

    private static String clean(String text) {
        String s = text == null ? "" : text.trim();
        return s.length() > MAX_TEXT ? s.substring(0, MAX_TEXT) : s;
    }

    private static String iso(LocalDateTime time) {
        return time == null ? null : time.atZone(ZoneId.systemDefault()).toInstant().toString();
    }

    private void log(String username, String role, String action, String tenderId, String details) {
        String canonical = WorkflowPermissions.canonicalRole(role);
        String text = details.replace('\n', ' ');
        activityLogRepository.save(new ActivityLog(username, canonical.isEmpty() ? role : canonical, action, tenderId,
                new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()), text.length() > 255 ? text.substring(0, 252) + "..." : text));
    }
}
