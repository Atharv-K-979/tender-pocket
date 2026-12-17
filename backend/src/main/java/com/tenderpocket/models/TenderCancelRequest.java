package com.tenderpocket.models;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/**
 * A request to cancel a tender. Any team can ask; MIS Team or Admin approves or rejects it. An approved
 * request tags the tender "Skipped" (the tender is never deleted). Only Admin can bring a Skipped tender back.
 */
@Entity
@Table(name = "tender_cancel_requests", indexes = {
        @Index(name = "idx_cancel_requests_tender", columnList = "tender_id"),
        @Index(name = "idx_cancel_requests_status", columnList = "status")
})
public class TenderCancelRequest {

    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
    public static final String WITHDRAWN = "WITHDRAWN";
    /** Approved earlier, then Admin brought the tender back. */
    public static final String RESTORED = "RESTORED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tender_id", nullable = false)
    private String tenderId;

    @Column(name = "status", nullable = false)
    private String status = PENDING;

    @Column(name = "reason", columnDefinition = "TEXT")
    private String reason;

    @Column(name = "requested_by", nullable = false)
    private String requestedBy;

    @Column(name = "requested_role")
    private String requestedRole;

    @Column(name = "requested_at")
    private LocalDateTime requestedAt = LocalDateTime.now();

    /** The workflow step the tender was at when the request was made. */
    @Column(name = "stage_at_request")
    private String stageAtRequest;

    @Column(name = "reviewed_by")
    private String reviewedBy;

    @Column(name = "reviewed_role")
    private String reviewedRole;

    @Column(name = "review_comment", columnDefinition = "TEXT")
    private String reviewComment;

    @Column(name = "reviewed_at")
    private LocalDateTime reviewedAt;

    /** The tender status before it was tagged Skipped; given back on restore. */
    @Column(name = "status_before_skip")
    private String statusBeforeSkip;

    @Column(name = "restored_by")
    private String restoredBy;

    @Column(name = "restored_at")
    private LocalDateTime restoredAt;

    public TenderCancelRequest() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTenderId() { return tenderId; }
    public void setTenderId(String tenderId) { this.tenderId = tenderId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getRequestedBy() { return requestedBy; }
    public void setRequestedBy(String requestedBy) { this.requestedBy = requestedBy; }
    public String getRequestedRole() { return requestedRole; }
    public void setRequestedRole(String requestedRole) { this.requestedRole = requestedRole; }
    public LocalDateTime getRequestedAt() { return requestedAt; }
    public void setRequestedAt(LocalDateTime requestedAt) { this.requestedAt = requestedAt; }
    public String getStageAtRequest() { return stageAtRequest; }
    public void setStageAtRequest(String stageAtRequest) { this.stageAtRequest = stageAtRequest; }
    public String getReviewedBy() { return reviewedBy; }
    public void setReviewedBy(String reviewedBy) { this.reviewedBy = reviewedBy; }
    public String getReviewedRole() { return reviewedRole; }
    public void setReviewedRole(String reviewedRole) { this.reviewedRole = reviewedRole; }
    public String getReviewComment() { return reviewComment; }
    public void setReviewComment(String reviewComment) { this.reviewComment = reviewComment; }
    public LocalDateTime getReviewedAt() { return reviewedAt; }
    public void setReviewedAt(LocalDateTime reviewedAt) { this.reviewedAt = reviewedAt; }
    public String getStatusBeforeSkip() { return statusBeforeSkip; }
    public void setStatusBeforeSkip(String statusBeforeSkip) { this.statusBeforeSkip = statusBeforeSkip; }
    public String getRestoredBy() { return restoredBy; }
    public void setRestoredBy(String restoredBy) { this.restoredBy = restoredBy; }
    public LocalDateTime getRestoredAt() { return restoredAt; }
    public void setRestoredAt(LocalDateTime restoredAt) { this.restoredAt = restoredAt; }
}
