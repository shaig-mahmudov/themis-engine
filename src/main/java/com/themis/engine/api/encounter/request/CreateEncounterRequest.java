package com.themis.engine.api.encounter.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateEncounterRequest(
    @NotBlank(message = "Encounter name cannot be blank")
    @Size(max = 255, message = "Encounter name must not exceed 255 characters")
    String name
) {}
