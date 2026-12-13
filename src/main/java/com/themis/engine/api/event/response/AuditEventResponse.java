package com.themis.engine.api.event.response;

import com.themis.engine.domain.event.DomainEventType;

import java.time.Instant;
import java.util.Map;

/**
 * HTTP/SSE projection DTO for a committed domain audit event.
 */
public record AuditEventResponse(
    String eventId,
    DomainEventType eventType,
    Instant occurredAt,
    String characterId,
    String targetCharacterId,
    String encounterId,
    String summary,
    Map<String, Object> details
) {
}
