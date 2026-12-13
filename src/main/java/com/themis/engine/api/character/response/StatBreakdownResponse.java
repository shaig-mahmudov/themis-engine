package com.themis.engine.api.character.response;

import com.themis.engine.api.common.dto.ModifierDto;
import com.themis.engine.domain.StatType;
import com.themis.engine.domain.SuppressionReason;

import java.util.List;

/**
 * Explainable calculation breakdown DTO returned for character stat explanation queries.
 */
public record StatBreakdownResponse(
    StatType statType,
    String weaponId,
    int baseValue,
    List<StatComponentDto> components,
    List<ModifierDto> appliedModifiers,
    List<SuppressedModifierDto> suppressedModifiers,
    Integer armorMaxDexBonus,
    boolean armorDexCapApplied,
    int finalValue,
    List<String> notes
) {
    public record StatComponentDto(String label, int value) {}

    public record SuppressedModifierDto(
        ModifierDto modifier,
        SuppressionReason reason,
        String explanation
    ) {}
}
