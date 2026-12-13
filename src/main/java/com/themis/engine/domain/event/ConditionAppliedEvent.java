package com.themis.engine.domain.event;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Emitted when a condition is applied to a character.
 */
public record ConditionAppliedEvent(
    String eventId,
    Instant occurredAt,
    String characterId,
    String conditionId,
    String conditionName,
    Integer durationRounds,
    String stackingGroup
) implements DomainEvent {

    public ConditionAppliedEvent(
        String characterId,
        String conditionId,
        String conditionName,
        Integer durationRounds,
        String stackingGroup
    ) {
        this(
            UUID.randomUUID().toString(),
            Instant.now(),
            characterId,
            conditionId,
            conditionName,
            durationRounds,
            stackingGroup
        );
    }

    @Override
    public DomainEventType eventType() {
        return DomainEventType.CONDITION_APPLIED;
    }

    @Override
    public String encounterId() {
        return null;
    }

    @Override
    public String summary() {
        return "Condition '" + conditionName + "' applied to character " + characterId;
    }

    @Override
    public Map<String, Object> details() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("characterId", characterId);
        map.put("conditionId", conditionId);
        map.put("conditionName", conditionName);
        if (durationRounds != null) {
            map.put("durationRounds", durationRounds);
        }
        if (stackingGroup != null) {
            map.put("stackingGroup", stackingGroup);
        }
        return Map.copyOf(map);
    }
}
