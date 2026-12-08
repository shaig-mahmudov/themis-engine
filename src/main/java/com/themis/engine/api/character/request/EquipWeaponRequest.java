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
import java.util.List;
import java.util.Map;

/**
 * Request DTO for equipping weapons to a character.
 */
public record EquipWeaponRequest(
    @NotBlank(message = "Weapon ID cannot be blank")
    String id,

    @NotBlank(message = "Weapon Name cannot be blank")
    String name,

    @NotNull(message = "Weapon type cannot be null")
    WeaponType type,

    Map<
        @NotNull(message = "Modifier stat type cannot be null") StatType,
        @NotNull(message = "Modifier list cannot be null") List<@NotNull(message = "Modifier entry cannot be null") @Valid ModifierDto>
    > modifiers,

    @NotBlank(message = "Damage roll cannot be blank")
    @Pattern(
        regexp = "^\\s*(?:[1-9]\\d*)?\\s*d\\s*[1-9]\\d*(?:\\s*[+-]\\s*\\d+)?\\s*$",
        message = "Damage roll must use valid dice notation (e.g., 1d8, 2d6+3)"
    )
    String damageRoll,

    @Min(value = 15, message = "Critical threat minimum must be at least 15")
    @Max(value = 20, message = "Critical threat minimum cannot be greater than 20")
    int criticalThreatMin,

    @Min(value = 2, message = "Critical multiplier must be at least 2")
    int criticalMultiplier
) {}
