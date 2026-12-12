package com.themis.engine.api.encounter.request;

import com.themis.engine.domain.CombatantType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record AddParticipantRequest(
    @NotBlank(message = "Combatant ID cannot be blank")
    @Size(max = 255, message = "Combatant ID must not exceed 255 characters")
    String combatantId,

    @NotNull(message = "Combatant Type cannot be null")
    CombatantType combatantType,

    @Size(max = 255, message = "Participant name must not exceed 255 characters")
    String name,

    @Min(value = -50, message = "Dexterity modifier cannot be less than -50")
    @Max(value = 100, message = "Dexterity modifier cannot exceed 100")
    Integer dexterityModifier
) {}
