package com.themis.engine.domain.event;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Emitted when a character completes a full rest, resetting damage, turn state, and spell slots.
 */
public record CharacterRestedEvent(
    String eventId,
    Instant occurredAt,
    String characterId,
    int currentHitPoints
) implements DomainEvent {

    public CharacterRestedEvent(String characterId, int currentHitPoints) {
        this(UUID.randomUUID().toString(), Instant.now(), characterId, currentHitPoints);
    }

    @Override
    public DomainEventType eventType() {
        return DomainEventType.CHARACTER_RESTED;
    }

    @Override
    public String encounterId() {
        return null;
    }

    @Override
    public String summary() {
        return "Character " + characterId + " rested (HP=" + currentHitPoints + ")";
    }

    @Override
    public Map<String, Object> details() {
        return Map.of(
            "characterId", characterId,
            "currentHitPoints", currentHitPoints
        );
    }
}
