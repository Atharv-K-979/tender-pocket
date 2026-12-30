package com.tenderpocket.models;

import jakarta.persistence.*;

@Entity
@Table(name = "activity_log")
public class ActivityLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "username", nullable = false)
    private String username;

    @Column(name = "role", nullable = false)
    private String role;

    @Column(name = "action", nullable = false)
    private String action;

    @Column(name = "tender_id")
    private String tenderId;

    @Column(name = "timestamp", nullable = false)
    private String timestamp;

    @Column(name = "details")
    private String details;

    public ActivityLog() {}

    public ActivityLog(String username, String role, String action, String tenderId, String timestamp, String details) {
        this.username = username;
        this.role = role;
        this.action = action;
        this.tenderId = tenderId;
        this.timestamp = timestamp;
        this.details = shorten(details);
    }

    /** The column holds 255 characters: a longer text is cut, because otherwise the whole line is lost. */
    private static String shorten(String text) {
        return text != null && text.length() > 255 ? text.substring(0, 252) + "..." : text;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public String getTenderId() {
        return tenderId;
    }

    public void setTenderId(String tenderId) {
        this.tenderId = tenderId;
    }

    public String getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(String timestamp) {
        this.timestamp = timestamp;
    }

    public String getDetails() {
        return details;
    }

    public void setDetails(String details) {
        this.details = shorten(details);
    }
}
