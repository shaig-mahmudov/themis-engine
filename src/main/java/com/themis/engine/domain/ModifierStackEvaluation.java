package com.themis.engine.domain;

import java.util.List;

/**
 * Result of evaluating a {@link ModifierStack}, capturing applied modifiers, suppressed modifiers, and resolved total.
 */
public record ModifierStackEvaluation(
    int total,
    List<Modifier> appliedModifiers,
    List<SuppressedModifier> suppressedModifiers
) implements java.io.Serializable {
    private static final long serialVersionUID = 1L;

    public ModifierStackEvaluation {
        appliedModifiers = appliedModifiers != null ? List.copyOf(appliedModifiers) : List.of();
        suppressedModifiers = suppressedModifiers != null ? List.copyOf(suppressedModifiers) : List.of();
    }
}
