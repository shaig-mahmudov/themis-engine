package com.themis.engine.domain.event;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Emitted when damage is healed on a character.
 */
public record CharacterHealedEvent(
    String eventId,
    Instant occurredAt,
    String characterId,
    int amount,
    int currentHitPoints
) implements DomainEvent {

    public CharacterHealedEvent(String characterId, int amount, int currentHitPoints) {
        this(UUID.randomUUID().toString(), Instant.now(), characterId, amount, currentHitPoints);
    }

    @Override
    public DomainEventType eventType() {
        return DomainEventType.CHARACTER_HEALED;
    }

    @Override
    public String encounterId() {
        return null;
    }

    @Override
    public String summary() {
        return "Character " + characterId + " healed " + amount + " damage (HP=" + currentHitPoints + ")";
    }

    @Override
    public Map<String, Object> details() {
        return Map.of(
            "characterId", characterId,
            "amount", amount,
            "currentHitPoints", currentHitPoints
        );
    }
}
