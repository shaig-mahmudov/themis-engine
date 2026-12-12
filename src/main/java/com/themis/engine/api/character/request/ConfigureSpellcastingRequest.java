package com.themis.engine.api.character.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Data Transfer Object representing the request body to configure character spellcasting.
 */
public record ConfigureSpellcastingRequest(
    @Min(value = 1, message = "Caster level must be at least 1")
    @Max(value = 40, message = "Caster level cannot exceed 40")
    int casterLevel,

    @NotBlank(message = "Casting attribute cannot be blank")
    @Size(max = 50, message = "Casting attribute must not exceed 50 characters")
    String castingAttribute,

    @NotNull(message = "Max slots cannot be null")
    @Size(min = 10, max = 10, message = "Max slots must have exactly 10 elements (levels 0-9)")
    List<
        @NotNull(message = "Slot count cannot be null")
        @Min(value = 0, message = "Slot count cannot be negative")
        @Max(value = 100, message = "Slot count cannot exceed 100") Integer
    > maxSlots
) {}
