package com.themis.engine.api.combat.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Data Transfer Object representing the request body to resolve an attack.
 */
public record ResolveAttackRequest(
    @NotBlank(message = "Attacker ID cannot be blank")
    @Size(max = 255, message = "Attacker ID must not exceed 255 characters")
    String attackerId,

    @NotBlank(message = "Target ID cannot be blank")
    @Size(max = 255, message = "Target ID must not exceed 255 characters")
    String targetId,

    @NotBlank(message = "Weapon ID cannot be blank")
    @Size(max = 255, message = "Weapon ID must not exceed 255 characters")
    String weaponId,

    @Min(value = 1, message = "d20 roll must be at least 1")
    @Max(value = 20, message = "d20 roll cannot be greater than 20")
    Integer d20Roll,

    @Pattern(regexp = ".*\\S.*", message = "Encounter ID cannot be blank when provided")
    @Size(max = 255, message = "Encounter ID must not exceed 255 characters")
    String encounterId
) {}
