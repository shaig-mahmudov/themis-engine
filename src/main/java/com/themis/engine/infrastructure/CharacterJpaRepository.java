package com.themis.engine.infrastructure;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Spring Data JPA Repository for CharacterEntity.
 */
@Repository
public interface CharacterJpaRepository extends JpaRepository<CharacterEntity, String> {

    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("update CharacterEntity c set c.version = c.version + 1 where c.id = :id and c.version = :version")
    int incrementVersion(@Param("id") String id, @Param("version") Long version);

    Page<CharacterEntity> findByNameContainingIgnoreCase(String name, Pageable pageable);
}
