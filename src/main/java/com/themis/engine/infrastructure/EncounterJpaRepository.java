package com.themis.engine.infrastructure;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface EncounterJpaRepository extends JpaRepository<EncounterEntity, String> {

    @Override
    @EntityGraph(attributePaths = "participants")
    Optional<EncounterEntity> findById(String id);

    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("update EncounterEntity e set e.version = e.version + 1 where e.id = :id and e.version = :version")
    int incrementVersion(@Param("id") String id, @Param("version") Long version);

    @Query("select (count(p) > 0) from EncounterParticipantEntity p where p.id.combatantId = :characterId and p.combatantType = 'CHARACTER' and p.encounter.status <> 'COMPLETED'")
    boolean existsNonCompletedEncounterWithCharacter(@Param("characterId") String characterId);

    Page<EncounterEntity> findByStatus(String status, Pageable pageable);
}
