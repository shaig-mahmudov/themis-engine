package com.themis.engine.domain.event;

/**
 * Classifies committed domain lifecycle events stored in the audit log and streamed via SSE.
 */
public enum DomainEventType {
    CHARACTER_DAMAGED,
    CHARACTER_HEALED,
    CHARACTER_RESTED,
    CONDITION_APPLIED,
    CONDITION_EXPIRED,
    ATTACK_RESOLVED,
    ENCOUNTER_STARTED,
    TURN_ADVANCED,
    ENCOUNTER_COMPLETED
}
