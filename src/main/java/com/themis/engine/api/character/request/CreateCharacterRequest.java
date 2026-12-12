package com.themis.engine.api.character.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Data Transfer Object representing the request body to create a new Character.
 */
public record CreateCharacterRequest(
    @NotBlank(message = "Character ID cannot be blank")
    @Size(max = 255, message = "Character ID must not exceed 255 characters")
    String id,

    @NotBlank(message = "Character Name cannot be blank")
    @Size(max = 255, message = "Character Name must not exceed 255 characters")
    String name,

    @Min(value = 1, message = "Character Level must be at least 1")
    @Max(value = 40, message = "Character Level cannot exceed 40")
    int level,

    @Min(value = 1, message = "Base Strength must be at least 1")
    @Max(value = 100, message = "Base Strength cannot exceed 100")
    int baseStr,

    @Min(value = 1, message = "Base Dexterity must be at least 1")
    @Max(value = 100, message = "Base Dexterity cannot exceed 100")
    int baseDex,

    @Min(value = 1, message = "Base Constitution must be at least 1")
    @Max(value = 100, message = "Base Constitution cannot exceed 100")
    int baseCon,

    @Min(value = 1, message = "Base Intelligence must be at least 1")
    @Max(value = 100, message = "Base Intelligence cannot exceed 100")
    int baseInt,

    @Min(value = 1, message = "Base Wisdom must be at least 1")
    @Max(value = 100, message = "Base Wisdom cannot exceed 100")
    int baseWis,

    @Min(value = 1, message = "Base Charisma must be at least 1")
    @Max(value = 100, message = "Base Charisma cannot exceed 100")
    int baseCha,

    @Min(value = 1, message = "Base Hit Points must be at least 1")
    @Max(value = 10000, message = "Base Hit Points cannot exceed 10000")
    int baseHitPoints,

    @Min(value = 0, message = "Base Attack Bonus cannot be negative")
    @Max(value = 100, message = "Base Attack Bonus cannot exceed 100")
    int baseAttackBonus,

    @Min(value = 0, message = "Base Fortitude Save cannot be negative")
    @Max(value = 100, message = "Base Fortitude Save cannot exceed 100")
    int baseFortitude,

    @Min(value = 0, message = "Base Reflex Save cannot be negative")
    @Max(value = 100, message = "Base Reflex Save cannot exceed 100")
    int baseReflex,

    @Min(value = 0, message = "Base Will Save cannot be negative")
    @Max(value = 100, message = "Base Will Save cannot exceed 100")
    int baseWill
) {}
