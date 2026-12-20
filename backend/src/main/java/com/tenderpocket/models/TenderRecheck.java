package com.tenderpocket.models;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * A finished step to check again: it used values corrected in an earlier step, or the tender was reopened
 * from step 1 after a corrigendum. Its owner answers it with "Still correct" or by correcting the step too.
 * Final submission waits while one is open.
 */
@Entity
@Table(name = "tender_rechecks", indexes = {
        @Index(name = "idx_rechecks_tender", columnList = "tender_id"),
        @Index(name = "idx_rechecks_status", columnList = "status")
})
public class TenderRecheck {

    public static final String OPEN = "OPEN";
    public static final String STILL_CORRECT = "STILL_CORRECT";
    /** Answered by correcting the step itself. */
    public static final String UPDATED = "UPDATED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tender_id", nullable = false)
    private String tenderId;

    /** The step to check again (a CorrectionStep name). */
    @Column(name = "step", nullable = false, length = 30)
    private String step;

    /** The correction that changed the values this step used; null when a corrigendum is the cause. */
    @Column(name = "correction_id")
    private Long correctionId;

    /** The corrigendum because of which the tender was reopened from step 1 (TenderCorrigendum.decisionId). */
    @Column(name = "corrigendum_id")
    private Long corrigendumId;

    @Column(name = "status", nullable = false, length = 20)
    private String status = OPEN;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "closed_by")
    private String closedBy;

    @Column(name = "closed_role")
    private String closedRole;

    @Column(name = "closed_at")
    private LocalDateTime closedAt;

    public TenderRecheck() {}

    public TenderRecheck(String tenderId, String step, Long correctionId, LocalDateTime createdAt) {
        this.tenderId = tenderId;
        this.step = step;
        this.correctionId = correctionId;
        this.createdAt = createdAt;
    }

    /** A step to check again because the tender was reopened from step 1 after a corrigendum. */
    public static TenderRecheck forCorrigendum(String tenderId, String step, Long corrigendumId, LocalDateTime createdAt) {
        TenderRecheck recheck = new TenderRecheck(tenderId, step, null, createdAt);
        recheck.corrigendumId = corrigendumId;
        return recheck;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getTenderId() { return tenderId; }
    public void setTenderId(String tenderId) { this.tenderId = tenderId; }

    public String getStep() { return step; }
    public void setStep(String step) { this.step = step; }

    public Long getCorrectionId() { return correctionId; }
    public void setCorrectionId(Long correctionId) { this.correctionId = correctionId; }

    public Long getCorrigendumId() { return corrigendumId; }
    public void setCorrigendumId(Long corrigendumId) { this.corrigendumId = corrigendumId; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public String getClosedBy() { return closedBy; }
    public void setClosedBy(String closedBy) { this.closedBy = closedBy; }

    public String getClosedRole() { return closedRole; }
    public void setClosedRole(String closedRole) { this.closedRole = closedRole; }

    public LocalDateTime getClosedAt() { return closedAt; }
    public void setClosedAt(LocalDateTime closedAt) { this.closedAt = closedAt; }
}
