package com.themis.engine.api.common.dto;

import com.themis.engine.domain.ModifierType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * Validated API DTO representing a numerical bonus or penalty applied to a statistic.
 */
public record ModifierDto(
    int value,

    @NotNull(message = "Modifier type cannot be null")
    ModifierType type,

    @NotNull(message = "Modifier source cannot be null")
    @Valid
    ModifierSourceDto source
) {}
