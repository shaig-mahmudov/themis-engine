package com.themis.engine.domain.event;

import com.themis.engine.domain.CombatantType;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Emitted when the active participant turn advances inside an {@code ACTIVE} encounter.
 */
public record TurnAdvancedEvent(
    String eventId,
    Instant occurredAt,
    String encounterId,
    int round,
    String activeCombatantId,
    CombatantType activeCombatantType,
    String activeCombatantName
) implements DomainEvent {

    public TurnAdvancedEvent(
        String encounterId,
        int round,
        String activeCombatantId,
        CombatantType activeCombatantType,
        String activeCombatantName
    ) {
        this(
            UUID.randomUUID().toString(),
            Instant.now(),
            encounterId,
            round,
            activeCombatantId,
            activeCombatantType,
            activeCombatantName
        );
    }

    @Override
    public DomainEventType eventType() {
        return DomainEventType.TURN_ADVANCED;
    }

    @Override
    public String characterId() {
        return activeCombatantType == CombatantType.CHARACTER ? activeCombatantId : null;
    }

    @Override
    public String summary() {
        return "Encounter " + encounterId + " round " + round + " active turn: "
            + (activeCombatantName != null ? activeCombatantName : activeCombatantId);
    }

    @Override
    public Map<String, Object> details() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("encounterId", encounterId);
        map.put("round", round);
        if (activeCombatantId != null) {
            map.put("activeCombatantId", activeCombatantId);
        }
        if (activeCombatantType != null) {
            map.put("activeCombatantType", activeCombatantType.name());
        }
        if (activeCombatantName != null) {
            map.put("activeCombatantName", activeCombatantName);
        }
        return Map.copyOf(map);
    }
}
