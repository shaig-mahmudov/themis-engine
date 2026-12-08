package com.themis.engine.api.common.dto;

import com.themis.engine.domain.SourceType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Validated API DTO representing the origin of a stat modifier.
 */
public record ModifierSourceDto(
    @NotBlank(message = "Modifier source ID cannot be blank")
    String id,

    @NotBlank(message = "Modifier source name cannot be blank")
    String name,

    @NotNull(message = "Modifier source type cannot be null")
    SourceType type
) {}
