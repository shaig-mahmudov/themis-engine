package com.themis.engine.api.common.dto;

import com.themis.engine.domain.ModifierType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Validated API DTO representing a numerical bonus or penalty applied to a statistic.
 */
public record ModifierDto(
    @Min(value = -1000, message = "Modifier value cannot be less than -1000")
    @Max(value = 1000, message = "Modifier value cannot exceed 1000")
    int value,

    @NotNull(message = "Modifier type cannot be null")
    ModifierType type,

    @NotNull(message = "Modifier source cannot be null")
    @Valid
    ModifierSourceDto source
) {}
