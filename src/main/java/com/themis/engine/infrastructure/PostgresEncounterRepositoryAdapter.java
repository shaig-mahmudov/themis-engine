package com.themis.engine.infrastructure;

import com.themis.engine.domain.CombatantType;
import com.themis.engine.domain.Encounter;
import com.themis.engine.domain.EncounterParticipant;
import com.themis.engine.domain.EncounterStatus;
import com.themis.engine.domain.EncounterStore;
import com.themis.engine.domain.PageResult;
import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.transaction.TransactionAwareCacheDecorator;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Component
public class PostgresEncounterRepositoryAdapter implements EncounterStore {

    private static final Logger log = LoggerFactory.getLogger(PostgresEncounterRepositoryAdapter.class);

    private final EncounterJpaRepository repository;
    private final CacheManager cacheManager;
    private final EntityManager entityManager;

    public PostgresEncounterRepositoryAdapter(EncounterJpaRepository repository) {
        this(repository, null, null);
    }

    public PostgresEncounterRepositoryAdapter(EncounterJpaRepository repository, CacheManager cacheManager) {
        this(repository, cacheManager, null);
    }

    @Autowired
    public PostgresEncounterRepositoryAdapter(
        EncounterJpaRepository repository,
        CacheManager cacheManager,
        EntityManager entityManager
    ) {
        this.repository = repository;
        this.cacheManager = cacheManager;
        this.entityManager = entityManager;
    }

    @Override
    @Transactional
    @CachePut(value = "encounters", key = "#encounter.id")
    public Encounter save(Encounter encounter) {
        if (encounter == null) {
            throw new IllegalArgumentException("Encounter cannot be null");
        }
        EncounterEntity entity = toEntity(encounter);
        try {
            boolean isUpdate = encounter.getVersion() != null;
            EncounterEntity savedEntity = repository.saveAndFlush(entity);
            // Adding/updating participants only mutates the inverse child table;
            // force an immediate root @Version increment so ETags and concurrency checks stay accurate.
            if (isUpdate && Objects.equals(savedEntity.getVersion(), encounter.getVersion())) {
                int updated = repository.incrementVersion(savedEntity.getId(), savedEntity.getVersion());
                if (updated == 0) {
                    throw new ObjectOptimisticLockingFailureException(EncounterEntity.class, savedEntity.getId());
                }
                long nextVersion = savedEntity.getVersion() + 1;
                Encounter domainResult = toDomain(savedEntity);
                domainResult.restoreVersion(nextVersion);
                if (entityManager != null) {
                    entityManager.detach(savedEntity);
                }
                return domainResult;
            }
            return toDomain(savedEntity);
        } catch (OptimisticLockingFailureException | OptimisticLockException ex) {
            evictEncounterCache(encounter.getId());
            throw ex;
        }
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = "encounters", key = "#id", unless = "#result == null")
    public Optional<Encounter> findById(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Encounter ID cannot be null or blank");
        }
        return repository.findById(id).map(this::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Encounter> findFreshById(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Encounter ID cannot be null or blank");
        }
        return repository.findById(id).map(this::toDomain);
    }

    @Override
    @Transactional
    @CacheEvict(value = "encounters", key = "#id")
    public boolean deleteById(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Encounter ID cannot be null or blank");
        }
        Optional<EncounterEntity> existing = repository.findById(id);
        if (existing.isEmpty()) {
            return false;
        }
        repository.delete(existing.get());
        repository.flush();
        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsNonCompletedEncounterWithCharacter(String characterId) {
        if (characterId == null || characterId.isBlank()) {
            throw new IllegalArgumentException("Character ID cannot be null or blank");
        }
        return repository.existsNonCompletedEncounterWithCharacter(characterId);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<Encounter> findPage(EncounterStatus status, int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("Page index cannot be negative");
        }
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("Page size must be between 1 and 100");
        }
        Pageable pageable = PageRequest.of(page, size, Sort.by("id").ascending());
        Page<EncounterEntity> entityPage = status == null
            ? repository.findAll(pageable)
            : repository.findByStatus(status.name(), pageable);
        List<Encounter> items = entityPage.getContent().stream().map(this::toDomain).toList();
        return new PageResult<>(items, entityPage.getNumber(), entityPage.getSize(), entityPage.getTotalElements(), entityPage.getTotalPages());
    }

    private void evictEncounterCache(String encounterId) {
        if (cacheManager != null && encounterId != null) {
            try {
                Cache cache = cacheManager.getCache("encounters");
                // Unwrap TransactionAwareCacheDecorator so eviction executes immediately
                // even when the surrounding transaction is about to roll back.
                if (cache instanceof TransactionAwareCacheDecorator decorator) {
                    cache = decorator.getTargetCache();
                }
                if (cache != null) {
                    cache.evictIfPresent(encounterId);
                }
            } catch (RuntimeException cacheEx) {
                log.warn("Failed to evict encounter '{}' from cache during rollback: {}", encounterId, cacheEx.getMessage());
            }
        }
    }

    private EncounterEntity toEntity(Encounter domain) {
        EncounterEntity entity = new EncounterEntity();
        entity.setId(domain.getId());
        entity.setVersion(domain.getVersion());
        entity.setName(domain.getName());
        entity.setStatus(domain.getStatus().name());
        entity.setCurrentRound(domain.getCurrentRound());
        entity.setActiveParticipantIndex(domain.getActiveParticipantIndex());

        List<EncounterParticipant> participants = domain.getParticipants();
        for (int i = 0; i < participants.size(); i++) {
            EncounterParticipant p = participants.get(i);
            entity.addParticipant(new EncounterParticipantEntity(
                entity,
                p.combatantId(),
                p.combatantType().name(),
                p.name(),
                p.initiativeRoll(),
                p.initiativeTotal(),
                p.dexterityModifier(),
                i
            ));
        }

        return entity;
    }

    private Encounter toDomain(EncounterEntity entity) {
        List<EncounterParticipant> domainParticipants = new ArrayList<>();
        for (EncounterParticipantEntity p : entity.getParticipants()) {
            domainParticipants.add(new EncounterParticipant(
                p.getCombatantId(),
                CombatantType.valueOf(p.getCombatantType()),
                p.getName(),
                p.getInitiativeRoll(),
                p.getInitiativeTotal(),
                p.getDexterityModifier()
            ));
        }

        Encounter encounter = new Encounter(
            entity.getId(),
            entity.getName(),
            EncounterStatus.valueOf(entity.getStatus()),
            entity.getCurrentRound(),
            entity.getActiveParticipantIndex(),
            domainParticipants
        );
        encounter.restoreVersion(entity.getVersion());
        return encounter;
    }
}
