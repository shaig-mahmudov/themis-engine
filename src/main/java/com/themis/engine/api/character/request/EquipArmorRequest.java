package com.themis.engine.api.character.request;

import com.themis.engine.api.common.dto.ModifierDto;
import com.themis.engine.domain.StatType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * Request DTO for equipping armor to a character.
 */
public record EquipArmorRequest(
    @NotBlank(message = "Armor ID cannot be blank")
    @Size(max = 255, message = "Armor ID must not exceed 255 characters")
    String id,

    @NotBlank(message = "Armor Name cannot be blank")
    @Size(max = 255, message = "Armor Name must not exceed 255 characters")
    String name,

    @Size(max = 32, message = "Modifiers map cannot exceed 32 entries")
    Map<
        @NotNull(message = "Modifier stat type cannot be null") StatType,
        @NotNull(message = "Modifier list cannot be null")
        @Size(max = 64, message = "Modifier list cannot exceed 64 entries")
        List<@NotNull(message = "Modifier entry cannot be null") @Valid ModifierDto>
    > modifiers,

    @Min(value = 0, message = "Max dexterity bonus cannot be negative")
    @Max(value = 100, message = "Max dexterity bonus cannot exceed 100")
    Integer maxDexterityBonus
) {}
