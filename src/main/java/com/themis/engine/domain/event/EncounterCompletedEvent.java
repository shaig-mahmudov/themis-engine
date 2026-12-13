package com.themis.engine.domain.event;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Emitted when an encounter completes (explicitly ended or after removing the final active participant).
 */
public record EncounterCompletedEvent(
    String eventId,
    Instant occurredAt,
    String encounterId,
    String encounterName,
    int totalRounds,
    String reason
) implements DomainEvent {

    public EncounterCompletedEvent(
        String encounterId,
        String encounterName,
        int totalRounds,
        String reason
    ) {
        this(UUID.randomUUID().toString(), Instant.now(), encounterId, encounterName, totalRounds, reason);
    }

    @Override
    public DomainEventType eventType() {
        return DomainEventType.ENCOUNTER_COMPLETED;
    }

    @Override
    public String characterId() {
        return null;
    }

    @Override
    public String summary() {
        return "Encounter '" + encounterName + "' (" + encounterId + ") completed at round " + totalRounds;
    }

    @Override
    public Map<String, Object> details() {
        return Map.of(
            "encounterId", encounterId,
            "encounterName", encounterName,
            "totalRounds", totalRounds,
            "reason", reason
        );
    }
}
