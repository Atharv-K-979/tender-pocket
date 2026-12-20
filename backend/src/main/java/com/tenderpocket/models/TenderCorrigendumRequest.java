package com.tenderpocket.models;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/** Another team asks MIS Team / Admin to reopen a tender from step 1 because of a corrigendum. */
@Entity
@Table(name = "tender_corrigendum_requests", indexes = {
        @Index(name = "idx_corrigendum_requests_tender", columnList = "tender_id"),
        @Index(name = "idx_corrigendum_requests_status", columnList = "status")
})
public class TenderCorrigendumRequest {

    public static final String PENDING = "PENDING";
    /** Answered with "Reopen from step 1". */
    public static final String APPROVED = "APPROVED";
    /** Answered with "Continue without change". */
    public static final String REJECTED = "REJECTED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tender_id", nullable = false)
    private String tenderId;

    @Column(name = "reason", nullable = false, columnDefinition = "TEXT")
    private String reason;

    @Column(name = "status", nullable = false, length = 20)
    private String status = PENDING;

    @Column(name = "requested_by", nullable = false)
    private String requestedBy;

    @Column(name = "requested_role")
    private String requestedRole;

    @Column(name = "requested_at", nullable = false)
    private LocalDateTime requestedAt = LocalDateTime.now();

    @Column(name = "answered_by")
    private String answeredBy;

    @Column(name = "answered_at")
    private LocalDateTime answeredAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getTenderId() { return tenderId; }
    public void setTenderId(String tenderId) { this.tenderId = tenderId; }

    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getRequestedBy() { return requestedBy; }
    public void setRequestedBy(String requestedBy) { this.requestedBy = requestedBy; }

    public String getRequestedRole() { return requestedRole; }
    public void setRequestedRole(String requestedRole) { this.requestedRole = requestedRole; }

    public LocalDateTime getRequestedAt() { return requestedAt; }
    public void setRequestedAt(LocalDateTime requestedAt) { this.requestedAt = requestedAt; }

    public String getAnsweredBy() { return answeredBy; }
    public void setAnsweredBy(String answeredBy) { this.answeredBy = answeredBy; }

    public LocalDateTime getAnsweredAt() { return answeredAt; }
    public void setAnsweredAt(LocalDateTime answeredAt) { this.answeredAt = answeredAt; }
}
