package com.themis.engine.domain;

/**
 * Records a modifier that did not contribute to a {@link ModifierStack} total along with the rule explanation.
 */
public record SuppressedModifier(
    Modifier modifier,
    SuppressionReason reason,
    String explanation
) implements java.io.Serializable {
    private static final long serialVersionUID = 1L;

    public SuppressedModifier {
        if (modifier == null) {
            throw new IllegalArgumentException("Suppressed modifier cannot be null");
        }
        if (reason == null) {
            throw new IllegalArgumentException("Suppression reason cannot be null");
        }
        if (explanation == null || explanation.isBlank()) {
            throw new IllegalArgumentException("Suppression explanation cannot be null or blank");
        }
    }
}
