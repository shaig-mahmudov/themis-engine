package com.themis.engine.domain.event;

import com.themis.engine.domain.PageResult;

/**
 * Outbound persistence port for the append-only domain audit event log.
 */
public interface DomainEventStore {

    AuditEventRecord append(AuditEventRecord record);

    PageResult<AuditEventRecord> findByEncounterId(String encounterId, int page, int size);

    PageResult<AuditEventRecord> findByCharacterId(String characterId, int page, int size);
}
