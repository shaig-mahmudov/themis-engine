package com.themis.engine.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.themis.engine.domain.PageResult;
import com.themis.engine.domain.event.AuditEventRecord;
import com.themis.engine.domain.event.DomainEventStore;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * PostgreSQL-backed {@link DomainEventStore} implementation storing append-only
 * committed domain audit records.
 */
@Repository
public class PostgresDomainEventRepositoryAdapter implements DomainEventStore {

    private static final TypeReference<Map<String, Object>> DETAILS_TYPE = new TypeReference<>() {};

    private final DomainAuditEventJpaRepository jpaRepository;
    private final ObjectMapper objectMapper;

    public PostgresDomainEventRepositoryAdapter(
        DomainAuditEventJpaRepository jpaRepository,
        ObjectMapper objectMapper
    ) {
        this.jpaRepository = jpaRepository;
        this.objectMapper = objectMapper;
    }

    @Override
    public AuditEventRecord append(AuditEventRecord record) {
        if (record == null) {
            throw new IllegalArgumentException("AuditEventRecord cannot be null");
        }
        String detailsJson = serializeDetails(record.details());
        DomainAuditEventEntity entity = new DomainAuditEventEntity(
            record.eventId(),
            record.eventType(),
            record.occurredAt(),
            record.characterId(),
            record.targetCharacterId(),
            record.encounterId(),
            truncateSummary(record.summary()),
            detailsJson
        );
        DomainAuditEventEntity saved = jpaRepository.save(entity);
        return toRecord(saved);
    }

    @Override
    public PageResult<AuditEventRecord> findByEncounterId(String encounterId, int page, int size) {
        Page<DomainAuditEventEntity> result = jpaRepository.findByEncounterIdOrderByOccurredAtDescIdAsc(
            encounterId,
            PageRequest.of(page, size)
        );
        return toPageResult(result);
    }

    @Override
    public PageResult<AuditEventRecord> findByCharacterId(String characterId, int page, int size) {
        Page<DomainAuditEventEntity> result = jpaRepository.findAllForCharacter(
            characterId,
            PageRequest.of(page, size)
        );
        return toPageResult(result);
    }

    private PageResult<AuditEventRecord> toPageResult(Page<DomainAuditEventEntity> page) {
        List<AuditEventRecord> items = page.getContent().stream().map(this::toRecord).toList();
        return new PageResult<>(
            items,
            page.getNumber(),
            page.getSize(),
            page.getTotalElements(),
            page.getTotalPages()
        );
    }

    private AuditEventRecord toRecord(DomainAuditEventEntity entity) {
        return new AuditEventRecord(
            entity.getId(),
            entity.getEventType(),
            entity.getOccurredAt(),
            entity.getCharacterId(),
            entity.getTargetCharacterId(),
            entity.getEncounterId(),
            entity.getSummary(),
            deserializeDetails(entity.getDetailsJson())
        );
    }

    private String serializeDetails(Map<String, Object> details) {
        try {
            return objectMapper.writeValueAsString(details != null ? details : Map.of());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize domain event details", ex);
        }
    }

    private Map<String, Object> deserializeDetails(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, DETAILS_TYPE);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to deserialize domain event details", ex);
        }
    }

    private static String truncateSummary(String summary) {
        return summary.length() <= 500 ? summary : summary.substring(0, 500);
    }
}
