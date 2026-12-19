package com.tenderpocket.services;

import java.util.Locale;

/** The steps that can be reopened for correction, and the circle (1 to 7) each one belongs to. */
public enum CorrectionStep {
    ASSIGNMENT(1, "Assignment"),
    TECH_SPEC(2, "Technical specification"),
    BID_DOCS(3, "Bid documents"),
    EMD(4, "EMD payment"),
    PRICING(5, "Pricing"),
    DOC_CHECK(5, "Document check"),
    SUBMISSION(6, "Final submission"),
    OUTCOME(7, "Outcome");

    private final int circle;
    private final String label;

    CorrectionStep(int circle, String label) {
        this.circle = circle;
        this.label = label;
    }

    public int getCircle() { return circle; }

    public String getLabel() { return label; }

    /** The step of this name, or null. */
    public static CorrectionStep of(String name) {
        if (name == null) return null;
        try {
            return valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
