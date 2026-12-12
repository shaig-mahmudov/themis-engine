package com.themis.engine.api.character.request;

import com.themis.engine.api.common.dto.ModifierDto;
import com.themis.engine.domain.StatType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * Request DTO for applying conditions to a character.
 */
public record ApplyConditionRequest(
    @NotBlank(message = "Condition ID cannot be blank")
    @Size(max = 255, message = "Condition ID must not exceed 255 characters")
    String id,

    @NotBlank(message = "Condition Name cannot be blank")
    @Size(max = 255, message = "Condition Name must not exceed 255 characters")
    String name,

    @Size(max = 32, message = "Modifiers map cannot exceed 32 entries")
    Map<
        @NotNull(message = "Modifier stat type cannot be null") StatType,
        @NotNull(message = "Modifier list cannot be null")
        @Size(max = 64, message = "Modifier list cannot exceed 64 entries")
        List<@NotNull(message = "Modifier entry cannot be null") @Valid ModifierDto>
    > modifiers,

    @Min(value = 1, message = "Duration rounds must be at least 1")
    @Max(value = 10000, message = "Duration rounds cannot exceed 10000")
    Integer durationRounds,

    @Size(max = 255, message = "Stacking group must not exceed 255 characters")
    String stackingGroup
) {}
