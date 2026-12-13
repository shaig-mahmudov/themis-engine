package com.themis.engine.domain.event;

import java.time.Instant;
import java.util.Map;

/**
 * Sealed hierarchy of domain lifecycle events emitted inside transactional command boundaries
 * and projected only after successful transaction commit.
 */
public sealed interface DomainEvent permits
    AttackResolvedEvent,
    TurnAdvancedEvent,
    ConditionExpiredEvent,
    ConditionAppliedEvent,
    CharacterDamagedEvent,
    CharacterHealedEvent,
    CharacterRestedEvent,
    EncounterStartedEvent,
    EncounterCompletedEvent {

    String eventId();

    DomainEventType eventType();

    Instant occurredAt();

    String characterId();

    default String targetCharacterId() {
        return null;
    }

    String encounterId();

    String summary();

    Map<String, Object> details();

    default AuditEventRecord toAuditRecord() {
        return new AuditEventRecord(
            eventId(),
            eventType(),
            occurredAt(),
            characterId(),
            targetCharacterId(),
            encounterId(),
            summary(),
            details()
        );
    }
}
