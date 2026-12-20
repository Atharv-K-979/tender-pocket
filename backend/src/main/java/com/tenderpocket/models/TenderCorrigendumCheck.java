package com.tenderpocket.models;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * When a tender was last looked up on GeM for corrigenda. The ones not tried for longest go first, so that a
 * bid GeM does not answer for never keeps the others from being looked up.
 */
@Entity
@Table(name = "tender_corrigendum_checks")
public class TenderCorrigendumCheck {

    @Id
    @Column(name = "tender_id")
    private String tenderId;

    @Column(name = "tried_at", nullable = false)
    private LocalDateTime triedAt;

    /** The last time GeM answered; null when it never did. */
    @Column(name = "checked_at")
    private LocalDateTime checkedAt;

    public TenderCorrigendumCheck() {}

    public TenderCorrigendumCheck(String tenderId) {
        this.tenderId = tenderId;
    }

    public String getTenderId() { return tenderId; }
    public void setTenderId(String tenderId) { this.tenderId = tenderId; }

    public LocalDateTime getTriedAt() { return triedAt; }
    public void setTriedAt(LocalDateTime triedAt) { this.triedAt = triedAt; }

    public LocalDateTime getCheckedAt() { return checkedAt; }
    public void setCheckedAt(LocalDateTime checkedAt) { this.checkedAt = checkedAt; }
}
