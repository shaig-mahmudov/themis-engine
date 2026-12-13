package com.themis.engine.infrastructure;

import com.themis.engine.domain.event.DomainEventType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Append-only JPA entity persisting committed domain audit events (Flyway V10).
 */
@Entity
@Table(name = "domain_audit_events")
public class DomainAuditEventEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 64)
    private DomainEventType eventType;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "character_id")
    private String characterId;

    @Column(name = "target_character_id")
    private String targetCharacterId;

    @Column(name = "encounter_id")
    private String encounterId;

    @Column(nullable = false, length = 500)
    private String summary;

    @Column(name = "details_json", nullable = false, columnDefinition = "TEXT")
    private String detailsJson;

    protected DomainAuditEventEntity() {
    }

    public DomainAuditEventEntity(
        String id,
        DomainEventType eventType,
        Instant occurredAt,
        String characterId,
        String targetCharacterId,
        String encounterId,
        String summary,
        String detailsJson
    ) {
        this.id = id;
        this.eventType = eventType;
        this.occurredAt = occurredAt;
        this.characterId = characterId;
        this.targetCharacterId = targetCharacterId;
        this.encounterId = encounterId;
        this.summary = summary;
        this.detailsJson = detailsJson;
    }

    public String getId() {
        return id;
    }

    public DomainEventType getEventType() {
        return eventType;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public String getCharacterId() {
        return characterId;
    }

    public String getTargetCharacterId() {
        return targetCharacterId;
    }

    public String getEncounterId() {
        return encounterId;
    }

    public String getSummary() {
        return summary;
    }

    public String getDetailsJson() {
        return detailsJson;
    }
}
