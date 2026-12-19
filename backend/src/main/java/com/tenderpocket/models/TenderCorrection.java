package com.tenderpocket.models;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * One "Reopen for correction" of a finished step: who reopened it and why, the old and new values, and the
 * check it went through. Rows are never deleted while the tender exists, so they are also the history.
 * The tender itself keeps its stage and step statuses; new values reach it only when the correction is done.
 */
@Entity
@Table(name = "tender_corrections", indexes = {
        @Index(name = "idx_corrections_tender", columnList = "tender_id"),
        @Index(name = "idx_corrections_status", columnList = "status")
})
public class TenderCorrection {

    /** Reopened; its owner is correcting it. */
    public static final String OPEN = "OPEN";
    /** Corrected; waiting for the step's usual checker. */
    public static final String CHECKING = "CHECKING";
    /** The checker sent it back to its owner. */
    public static final String RETURNED = "RETURNED";
    public static final String DONE = "DONE";
    public static final String CANCELLED = "CANCELLED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tender_id", nullable = false)
    private String tenderId;

    /** A CorrectionStep name. Text, so that a later step needs no database change. */
    @Column(name = "step", nullable = false, length = 30)
    private String step;

    @Column(name = "status", nullable = false, length = 20)
    private String status = OPEN;

    @Column(name = "reason", columnDefinition = "TEXT", nullable = false)
    private String reason;

    @Column(name = "reopened_by", nullable = false)
    private String reopenedBy;

    @Column(name = "reopened_role")
    private String reopenedRole;

    @Column(name = "reopened_at", nullable = false)
    private LocalDateTime reopenedAt = LocalDateTime.now();

    /** The bid was already on the portal when the step was reopened. */
    @Column(name = "after_filing", nullable = false)
    private boolean afterFiling;

    /** The step's values when it was reopened (JSON). */
    @Column(name = "old_values", columnDefinition = "TEXT")
    private String oldValues;

    /** The corrected values (JSON); null until something was changed. */
    @Column(name = "new_values", columnDefinition = "TEXT")
    private String newValues;

    /** What changed, one sentence per line, e.g. "Quantity changed from 300 to 350". */
    @Column(name = "changes", columnDefinition = "TEXT")
    private String changes;

    /** A new document version was already generated for this correction, so it can no longer be cancelled. */
    @Column(name = "files_changed", nullable = false)
    private boolean filesChanged;

    /** When the corrected values were prepared: a later change of an earlier step still needs a check. */
    @Column(name = "prepared_at")
    private LocalDateTime preparedAt;

    @Column(name = "submitted_by")
    private String submittedBy;

    @Column(name = "submitted_at")
    private LocalDateTime submittedAt;

    @Column(name = "reviewed_by")
    private String reviewedBy;

    @Column(name = "reviewed_role")
    private String reviewedRole;

    @Column(name = "review_comment", columnDefinition = "TEXT")
    private String reviewComment;

    @Column(name = "reviewed_at")
    private LocalDateTime reviewedAt;

    @Column(name = "closed_by")
    private String closedBy;

    @Column(name = "closed_at")
    private LocalDateTime closedAt;

    public boolean isActive() {
        return OPEN.equals(status) || CHECKING.equals(status) || RETURNED.equals(status);
    }

    /** With its owner, who can change values (not with the checker). */
    public boolean isWithOwner() {
        return OPEN.equals(status) || RETURNED.equals(status);
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getTenderId() { return tenderId; }
    public void setTenderId(String tenderId) { this.tenderId = tenderId; }

    public String getStep() { return step; }
    public void setStep(String step) { this.step = step; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }

    public String getReopenedBy() { return reopenedBy; }
    public void setReopenedBy(String reopenedBy) { this.reopenedBy = reopenedBy; }

    public String getReopenedRole() { return reopenedRole; }
    public void setReopenedRole(String reopenedRole) { this.reopenedRole = reopenedRole; }

    public LocalDateTime getReopenedAt() { return reopenedAt; }
    public void setReopenedAt(LocalDateTime reopenedAt) { this.reopenedAt = reopenedAt; }

    public boolean isAfterFiling() { return afterFiling; }
    public void setAfterFiling(boolean afterFiling) { this.afterFiling = afterFiling; }

    public String getOldValues() { return oldValues; }
    public void setOldValues(String oldValues) { this.oldValues = oldValues; }

    public String getNewValues() { return newValues; }
    public void setNewValues(String newValues) { this.newValues = newValues; }

    public String getChanges() { return changes; }
    public void setChanges(String changes) { this.changes = changes; }

    public boolean isFilesChanged() { return filesChanged; }
    public void setFilesChanged(boolean filesChanged) { this.filesChanged = filesChanged; }

    public LocalDateTime getPreparedAt() { return preparedAt; }
    public void setPreparedAt(LocalDateTime preparedAt) { this.preparedAt = preparedAt; }

    public String getSubmittedBy() { return submittedBy; }
    public void setSubmittedBy(String submittedBy) { this.submittedBy = submittedBy; }

    public LocalDateTime getSubmittedAt() { return submittedAt; }
    public void setSubmittedAt(LocalDateTime submittedAt) { this.submittedAt = submittedAt; }

    public String getReviewedBy() { return reviewedBy; }
    public void setReviewedBy(String reviewedBy) { this.reviewedBy = reviewedBy; }

    public String getReviewedRole() { return reviewedRole; }
    public void setReviewedRole(String reviewedRole) { this.reviewedRole = reviewedRole; }

    public String getReviewComment() { return reviewComment; }
    public void setReviewComment(String reviewComment) { this.reviewComment = reviewComment; }

    public LocalDateTime getReviewedAt() { return reviewedAt; }
    public void setReviewedAt(LocalDateTime reviewedAt) { this.reviewedAt = reviewedAt; }

    public String getClosedBy() { return closedBy; }
    public void setClosedBy(String closedBy) { this.closedBy = closedBy; }

    public LocalDateTime getClosedAt() { return closedAt; }
    public void setClosedAt(LocalDateTime closedAt) { this.closedAt = closedAt; }
}
