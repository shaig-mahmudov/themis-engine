package com.themis.engine.domain;

/**
 * Represents a named structural term contributing to a calculated statistic breakdown.
 */
public record StatComponent(String label, int value) implements java.io.Serializable {
    private static final long serialVersionUID = 1L;

    public StatComponent {
        if (label == null || label.isBlank()) {
            throw new IllegalArgumentException("StatComponent label cannot be null or blank");
        }
    }
}
