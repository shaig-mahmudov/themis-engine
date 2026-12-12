package com.themis.engine.api.character.request;

import com.themis.engine.api.common.dto.ModifierDto;
import com.themis.engine.domain.StatType;
import com.themis.engine.domain.WeaponType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * Request DTO for equipping weapons to a character.
 */
public record EquipWeaponRequest(
    @NotBlank(message = "Weapon ID cannot be blank")
    @Size(max = 255, message = "Weapon ID must not exceed 255 characters")
    String id,

    @NotBlank(message = "Weapon Name cannot be blank")
    @Size(max = 255, message = "Weapon Name must not exceed 255 characters")
    String name,

    @NotNull(message = "Weapon type cannot be null")
    WeaponType type,

    @Size(max = 32, message = "Modifiers map cannot exceed 32 entries")
    Map<
        @NotNull(message = "Modifier stat type cannot be null") StatType,
        @NotNull(message = "Modifier list cannot be null")
        @Size(max = 64, message = "Modifier list cannot exceed 64 entries")
        List<@NotNull(message = "Modifier entry cannot be null") @Valid ModifierDto>
    > modifiers,

    @NotBlank(message = "Damage roll cannot be blank")
    @Size(max = 50, message = "Damage roll must not exceed 50 characters")
    @Pattern(
        regexp = "^\\s*(?:[1-9]\\d*)?\\s*d\\s*[1-9]\\d*(?:\\s*[+-]\\s*\\d+)?\\s*$",
        message = "Damage roll must use valid dice notation (e.g., 1d8, 2d6+3)"
    )
    String damageRoll,

    @Min(value = 15, message = "Critical threat minimum must be at least 15")
    @Max(value = 20, message = "Critical threat minimum cannot be greater than 20")
    int criticalThreatMin,

    @Min(value = 2, message = "Critical multiplier must be at least 2")
    @Max(value = 10, message = "Critical multiplier cannot be greater than 10")
    int criticalMultiplier
) {}
