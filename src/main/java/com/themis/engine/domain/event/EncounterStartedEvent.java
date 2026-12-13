package com.themis.engine.domain.event;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Emitted when an encounter transitions from {@code PENDING} to {@code ACTIVE}.
 */
public record EncounterStartedEvent(
    String eventId,
    Instant occurredAt,
    String encounterId,
    String encounterName,
    int participantCount,
    String activeCombatantId
) implements DomainEvent {

    public EncounterStartedEvent(
        String encounterId,
        String encounterName,
        int participantCount,
        String activeCombatantId
    ) {
        this(
            UUID.randomUUID().toString(),
            Instant.now(),
            encounterId,
            encounterName,
            participantCount,
            activeCombatantId
        );
    }

    @Override
    public DomainEventType eventType() {
        return DomainEventType.ENCOUNTER_STARTED;
    }

    @Override
    public String characterId() {
        return null;
    }

    @Override
    public String summary() {
        return "Encounter '" + encounterName + "' (" + encounterId + ") started with " + participantCount + " participants";
    }

    @Override
    public Map<String, Object> details() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("encounterId", encounterId);
        map.put("encounterName", encounterName);
        map.put("participantCount", participantCount);
        if (activeCombatantId != null) {
            map.put("activeCombatantId", activeCombatantId);
        }
        return Map.copyOf(map);
    }
}
