package com.themis.engine.infrastructure;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Spring Data JPA repository for querying append-only domain audit events.
 */
@Repository
public interface DomainAuditEventJpaRepository extends JpaRepository<DomainAuditEventEntity, String> {

    Page<DomainAuditEventEntity> findByEncounterIdOrderByOccurredAtDescIdAsc(String encounterId, Pageable pageable);

    @Query("""
        SELECT e
        FROM DomainAuditEventEntity e
        WHERE e.characterId = :characterId OR e.targetCharacterId = :characterId
        ORDER BY e.occurredAt DESC, e.id ASC
        """)
    Page<DomainAuditEventEntity> findAllForCharacter(@Param("characterId") String characterId, Pageable pageable);
}
