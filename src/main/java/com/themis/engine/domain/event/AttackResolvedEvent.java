package com.themis.engine.domain.event;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Emitted when a combat attack is resolved between an attacker and target.
 */
public record AttackResolvedEvent(
    String eventId,
    Instant occurredAt,
    String attackerId,
    String targetId,
    String weaponId,
    String encounterId,
    boolean hit,
    boolean critical,
    int attackRoll,
    int confirmationRoll,
    int damageDealt,
    String summary
) implements DomainEvent {

    public AttackResolvedEvent(
        String attackerId,
        String targetId,
        String weaponId,
        String encounterId,
        boolean hit,
        boolean critical,
        int attackRoll,
        int confirmationRoll,
        int damageDealt,
        String summary
    ) {
        this(
            UUID.randomUUID().toString(),
            Instant.now(),
            attackerId,
            targetId,
            weaponId,
            encounterId,
            hit,
            critical,
            attackRoll,
            confirmationRoll,
            damageDealt,
            summary
        );
    }

    @Override
    public DomainEventType eventType() {
        return DomainEventType.ATTACK_RESOLVED;
    }

    @Override
    public String characterId() {
        return attackerId;
    }

    @Override
    public String targetCharacterId() {
        return targetId;
    }

    @Override
    public Map<String, Object> details() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("attackerId", attackerId);
        map.put("targetId", targetId);
        if (weaponId != null) {
            map.put("weaponId", weaponId);
        }
        if (encounterId != null) {
            map.put("encounterId", encounterId);
        }
        map.put("hit", hit);
        map.put("critical", critical);
        map.put("attackRoll", attackRoll);
        map.put("confirmationRoll", confirmationRoll);
        map.put("damageDealt", damageDealt);
        return Map.copyOf(map);
    }
}
