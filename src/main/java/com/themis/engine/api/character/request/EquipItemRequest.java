package com.themis.engine.api.character.request;

import com.themis.engine.api.common.dto.ModifierDto;
import com.themis.engine.domain.StatType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * Request DTO for equipping items to a character.
 */
public record EquipItemRequest(
    @NotBlank(message = "Item ID cannot be blank")
    @Size(max = 255, message = "Item ID must not exceed 255 characters")
    String id,

    @NotBlank(message = "Item Name cannot be blank")
    @Size(max = 255, message = "Item Name must not exceed 255 characters")
    String name,

    @Size(max = 32, message = "Modifiers map cannot exceed 32 entries")
    Map<
        @NotNull(message = "Modifier stat type cannot be null") StatType,
        @NotNull(message = "Modifier list cannot be null")
        @Size(max = 64, message = "Modifier list cannot exceed 64 entries")
        List<@NotNull(message = "Modifier entry cannot be null") @Valid ModifierDto>
    > modifiers
) {}
