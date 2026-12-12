package com.themis.engine.api.encounter.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;

public record StartEncounterRequest(
    @Size(max = 256, message = "Manual rolls cannot exceed 256 entries")
    Map<
        @NotBlank(message = "Combatant ID in manual rolls cannot be blank")
        @Size(max = 255, message = "Combatant ID must not exceed 255 characters") String,
        @NotNull(message = "Manual initiative roll cannot be null")
        @Min(value = 1, message = "Manual initiative roll must be at least 1")
        @Max(value = 20, message = "Manual initiative roll cannot be greater than 20") Integer
    > manualRolls
) {}
