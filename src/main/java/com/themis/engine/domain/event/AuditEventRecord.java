package com.themis.engine.domain.event;

import java.time.Instant;
import java.util.Map;

/**
 * Immutable persisted audit log entry / SSE payload projection of a committed {@link DomainEvent}.
 */
public record AuditEventRecord(
    String eventId,
    DomainEventType eventType,
    Instant occurredAt,
    String characterId,
    String targetCharacterId,
    String encounterId,
    String summary,
    Map<String, Object> details
) {
    public AuditEventRecord {
        if (eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException("Event ID cannot be null or blank");
        }
        if (eventType == null) {
            throw new IllegalArgumentException("Event type cannot be null");
        }
        if (occurredAt == null) {
            throw new IllegalArgumentException("Occurred timestamp cannot be null");
        }
        if (summary == null || summary.isBlank()) {
            throw new IllegalArgumentException("Event summary cannot be null or blank");
        }
        details = details != null ? Map.copyOf(details) : Map.of();
    }
}
