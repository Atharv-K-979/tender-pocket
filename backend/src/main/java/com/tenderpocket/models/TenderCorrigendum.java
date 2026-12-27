package com.tenderpocket.models;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * One corrigendum of a tender: a change the buyer published after the bid was floated. It is read from GeM
 * or added by hand. While it is WAITING the bid cannot be submitted: MIS Team or Admin first choose to reopen
 * the tender from step 1 or to continue without a change. Rows are never removed while the tender exists.
 */
@Entity
@Table(name = "tender_corrigenda",
        uniqueConstraints = @UniqueConstraint(name = "uq_corrigenda_gem_entry", columnNames = {"tender_id", "gem_id"}),
        indexes = @Index(name = "idx_corrigenda_status", columnList = "status"))
public class TenderCorrigendum {

    public static final String WAITING = "WAITING";
    public static final String REOPENED = "REOPENED";
    public static final String CONTINUED = "CONTINUED";
    /** Published before the tender started: only listed, nobody is asked. */
    public static final String EARLIER = "EARLIER";

    public static final String GEM = "GEM";
    public static final String MANUAL = "MANUAL";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tender_id", nullable = false)
    private String tenderId;

    @Column(name = "source", nullable = false, length = 10)
    private String source = GEM;

    /** GeM's own number of this entry; null when it was added by hand. */
    @Column(name = "gem_id", length = 40)
    private String gemId;

    /** When the buyer published it, as "yyyy-MM-dd HH:mm:ss" in India time, like the dates of the tender. */
    @Column(name = "published_at", nullable = false, length = 30)
    private String publishedAt;

    @Column(name = "old_end_date", length = 30)
    private String oldEndDate;

    @Column(name = "new_end_date", length = 30)
    private String newEndDate;

    @Column(name = "old_opening_date", length = 30)
    private String oldOpeningDate;

    @Column(name = "new_opening_date", length = 30)
    private String newOpeningDate;

    /** GeM extended the bid by itself, without the buyer. */
    @Column(name = "auto_extension", nullable = false)
    private boolean autoExtension;

    /** What else changed: other text of the GeM entry, or what MIS Team wrote. */
    @Column(name = "note", columnDefinition = "TEXT")
    private String note;

    /** The bid quantity GeM showed when this entry was found, when it was not the tender's own. */
    @Column(name = "gem_quantity")
    private Integer gemQuantity;

    /** Where the corrigendum document is on GeM. */
    @Column(name = "file_url", length = 500)
    private String fileUrl;

    /** The stored copy, in the tender's document folder; null when there is none (yet). */
    @Column(name = "file_name")
    private String fileName;

    /** Recognises a document that was added by hand and is later found on GeM too. */
    @Column(name = "file_hash", length = 64)
    private String fileHash;

    @Column(name = "added_by")
    private String addedBy;

    @Column(name = "found_at", nullable = false)
    private LocalDateTime foundAt = LocalDateTime.now();

    @Column(name = "status", nullable = false, length = 20)
    private String status = WAITING;

    @Column(name = "decided_by")
    private String decidedBy;

    @Column(name = "decided_role")
    private String decidedRole;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    /** Corrigenda answered with one click share the ID of the newest one; the steps to check point to it. */
    @Column(name = "decision_id")
    private Long decisionId;

    public boolean isWaiting() { return WAITING.equals(status); }

    public boolean isEarlier() { return EARLIER.equals(status); }

    /** The corrigendum has a document, whether or not it could be downloaded. */
    public boolean hasDocument() { return fileName != null || fileUrl != null; }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getTenderId() { return tenderId; }
    public void setTenderId(String tenderId) { this.tenderId = tenderId; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }

    public String getGemId() { return gemId; }
    public void setGemId(String gemId) { this.gemId = gemId; }

    public String getPublishedAt() { return publishedAt; }
    public void setPublishedAt(String publishedAt) { this.publishedAt = publishedAt; }

    public String getOldEndDate() { return oldEndDate; }
    public void setOldEndDate(String oldEndDate) { this.oldEndDate = oldEndDate; }

    public String getNewEndDate() { return newEndDate; }
    public void setNewEndDate(String newEndDate) { this.newEndDate = newEndDate; }

    public String getOldOpeningDate() { return oldOpeningDate; }
    public void setOldOpeningDate(String oldOpeningDate) { this.oldOpeningDate = oldOpeningDate; }

    public String getNewOpeningDate() { return newOpeningDate; }
    public void setNewOpeningDate(String newOpeningDate) { this.newOpeningDate = newOpeningDate; }

    public boolean isAutoExtension() { return autoExtension; }
    public void setAutoExtension(boolean autoExtension) { this.autoExtension = autoExtension; }

    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }

    public Integer getGemQuantity() { return gemQuantity; }
    public void setGemQuantity(Integer gemQuantity) { this.gemQuantity = gemQuantity; }

    public String getFileUrl() { return fileUrl; }
    public void setFileUrl(String fileUrl) { this.fileUrl = fileUrl; }

    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }

    public String getFileHash() { return fileHash; }
    public void setFileHash(String fileHash) { this.fileHash = fileHash; }

    public String getAddedBy() { return addedBy; }
    public void setAddedBy(String addedBy) { this.addedBy = addedBy; }

    public LocalDateTime getFoundAt() { return foundAt; }
    public void setFoundAt(LocalDateTime foundAt) { this.foundAt = foundAt; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getDecidedBy() { return decidedBy; }
    public void setDecidedBy(String decidedBy) { this.decidedBy = decidedBy; }

    public String getDecidedRole() { return decidedRole; }
    public void setDecidedRole(String decidedRole) { this.decidedRole = decidedRole; }

    public LocalDateTime getDecidedAt() { return decidedAt; }
    public void setDecidedAt(LocalDateTime decidedAt) { this.decidedAt = decidedAt; }

    public Long getDecisionId() { return decisionId; }
    public void setDecisionId(Long decisionId) { this.decisionId = decisionId; }
}
