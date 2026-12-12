package com.themis.engine.api.common.dto;

import com.themis.engine.domain.SourceType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Validated API DTO representing the origin of a stat modifier.
 */
public record ModifierSourceDto(
    @NotBlank(message = "Modifier source ID cannot be blank")
    @Size(max = 255, message = "Modifier source ID must not exceed 255 characters")
    String id,

    @NotBlank(message = "Modifier source name cannot be blank")
    @Size(max = 255, message = "Modifier source name must not exceed 255 characters")
    String name,

    @NotNull(message = "Modifier source type cannot be null")
    SourceType type
) {}
