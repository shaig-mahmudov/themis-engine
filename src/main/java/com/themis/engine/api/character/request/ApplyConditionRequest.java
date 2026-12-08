package com.themis.engine.api.character.request;

import com.themis.engine.api.common.dto.ModifierDto;
import com.themis.engine.domain.StatType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;

/**
 * Request DTO for applying conditions to a character.
 */
public record ApplyConditionRequest(
    @NotBlank(message = "Condition ID cannot be blank")
    String id,

    @NotBlank(message = "Condition Name cannot be blank")
    String name,

    Map<
        @NotNull(message = "Modifier stat type cannot be null") StatType,
        @NotNull(message = "Modifier list cannot be null") List<@NotNull(message = "Modifier entry cannot be null") @Valid ModifierDto>
    > modifiers,

    @Min(value = 1, message = "Duration rounds must be at least 1")
    Integer durationRounds,

    String stackingGroup
) {}
