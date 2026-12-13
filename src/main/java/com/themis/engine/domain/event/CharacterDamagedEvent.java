package com.themis.engine.domain.event;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Emitted when direct damage is applied to a character.
 */
public record CharacterDamagedEvent(
    String eventId,
    Instant occurredAt,
    String characterId,
    int amount,
    int currentHitPoints,
    boolean conscious,
    boolean dead
) implements DomainEvent {

    public CharacterDamagedEvent(
        String characterId,
        int amount,
        int currentHitPoints,
        boolean conscious,
        boolean dead
    ) {
        this(UUID.randomUUID().toString(), Instant.now(), characterId, amount, currentHitPoints, conscious, dead);
    }

    @Override
    public DomainEventType eventType() {
        return DomainEventType.CHARACTER_DAMAGED;
    }

    @Override
    public String encounterId() {
        return null;
    }

    @Override
    public String summary() {
        return "Character " + characterId + " took " + amount + " damage (HP=" + currentHitPoints + ")";
    }

    @Override
    public Map<String, Object> details() {
        return Map.of(
            "characterId", characterId,
            "amount", amount,
            "currentHitPoints", currentHitPoints,
            "conscious", conscious,
            "dead", dead
        );
    }
}
