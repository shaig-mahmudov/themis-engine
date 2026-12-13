package com.themis.engine.domain;

import java.util.List;

/**
 * Explainable calculation breakdown for a single {@link StatType} on a {@link Character}.
 */
public record StatBreakdown(
    StatType statType,
    String weaponId,
    int baseValue,
    List<StatComponent> components,
    List<Modifier> appliedModifiers,
    List<SuppressedModifier> suppressedModifiers,
    Integer armorMaxDexBonus,
    boolean armorDexCapApplied,
    int finalValue,
    List<String> notes
) implements java.io.Serializable {
    private static final long serialVersionUID = 1L;

    public StatBreakdown {
        if (statType == null) {
            throw new IllegalArgumentException("StatType cannot be null");
        }
        components = components != null ? List.copyOf(components) : List.of();
        appliedModifiers = appliedModifiers != null ? List.copyOf(appliedModifiers) : List.of();
        suppressedModifiers = suppressedModifiers != null ? List.copyOf(suppressedModifiers) : List.of();
        notes = notes != null ? List.copyOf(notes) : List.of();
    }
}
