package com.themis.engine.domain.event;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Emitted when a timed status condition expires on turn start.
 */
public record ConditionExpiredEvent(
    String eventId,
    Instant occurredAt,
    String characterId,
    String encounterId,
    String conditionId,
    String conditionName,
    String stackingGroup
) implements DomainEvent {

    public ConditionExpiredEvent(
        String characterId,
        String encounterId,
        String conditionId,
        String conditionName,
        String stackingGroup
    ) {
        this(
            UUID.randomUUID().toString(),
            Instant.now(),
            characterId,
            encounterId,
            conditionId,
            conditionName,
            stackingGroup
        );
    }

    @Override
    public DomainEventType eventType() {
        return DomainEventType.CONDITION_EXPIRED;
    }

    @Override
    public String summary() {
        return "Condition '" + conditionName + "' (" + conditionId + ") expired on character " + characterId;
    }

    @Override
    public Map<String, Object> details() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("characterId", characterId);
        if (encounterId != null) {
            map.put("encounterId", encounterId);
        }
        map.put("conditionId", conditionId);
        map.put("conditionName", conditionName);
        if (stackingGroup != null) {
            map.put("stackingGroup", stackingGroup);
        }
        return Map.copyOf(map);
    }
}
