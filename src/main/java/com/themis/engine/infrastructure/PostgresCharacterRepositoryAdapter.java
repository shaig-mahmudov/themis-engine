package com.themis.engine.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.*;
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

import java.io.IOException;
import java.util.*;

/**
 * Adapter that connects the domain CharacterStore port to the database via CharacterJpaRepository.
 */
@Component
public class PostgresCharacterRepositoryAdapter implements CharacterStore {

    private static final Logger log = LoggerFactory.getLogger(PostgresCharacterRepositoryAdapter.class);

    private final CharacterJpaRepository repository;
    private final ObjectMapper objectMapper;
    private final CacheManager cacheManager;
    private final EntityManager entityManager;

    public PostgresCharacterRepositoryAdapter(CharacterJpaRepository repository, ObjectMapper objectMapper) {
        this(repository, objectMapper, null, null);
    }

    public PostgresCharacterRepositoryAdapter(
        CharacterJpaRepository repository,
        ObjectMapper objectMapper,
        CacheManager cacheManager
    ) {
        this(repository, objectMapper, cacheManager, null);
    }

    @Autowired
    public PostgresCharacterRepositoryAdapter(
        CharacterJpaRepository repository,
        ObjectMapper objectMapper,
        CacheManager cacheManager,
        EntityManager entityManager
    ) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.cacheManager = cacheManager;
        this.entityManager = entityManager;
    }

    @Override
    @Transactional
    @CachePut(value = "characters", key = "#character.id")
    public Character save(Character character) {
        if (character == null) {
            throw new IllegalArgumentException("Character cannot be null");
        }
        CharacterEntity entity = toEntity(character);
        try {
            boolean isUpdate = character.getVersion() != null;
            CharacterEntity savedEntity = repository.saveAndFlush(entity);
            // Inverse @OneToMany child-collection mutations do not dirty columns on the
            // parent table; force an immediate root @Version increment so concurrent
            // equipment/condition edits conflict properly and ETags advance deterministically.
            if (isUpdate && Objects.equals(savedEntity.getVersion(), character.getVersion())) {
                int updated = repository.incrementVersion(savedEntity.getId(), savedEntity.getVersion());
                if (updated == 0) {
                    throw new ObjectOptimisticLockingFailureException(CharacterEntity.class, savedEntity.getId());
                }
                long nextVersion = savedEntity.getVersion() + 1;
                Character domainResult = toDomain(savedEntity);
                domainResult.restoreVersion(nextVersion);
                if (entityManager != null) {
                    entityManager.detach(savedEntity);
                }
                return domainResult;
            }
            return toDomain(savedEntity);
        } catch (OptimisticLockingFailureException | OptimisticLockException ex) {
            evictCharacterCache(character.getId());
            throw ex;
        }
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = "characters", key = "#id", unless = "#result == null")
    public Optional<Character> findById(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("ID cannot be null or blank");
        }
        return repository.findById(id).map(this::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Character> findFreshById(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("ID cannot be null or blank");
        }
        return repository.findById(id).map(this::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsById(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("ID cannot be null or blank");
        }
        return repository.existsById(id);
    }

    @Override
    @Transactional
    @CacheEvict(value = "characters", key = "#id")
    public boolean deleteById(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("ID cannot be null or blank");
        }
        Optional<CharacterEntity> existing = repository.findById(id);
        if (existing.isEmpty()) {
            return false;
        }
        repository.delete(existing.get());
        repository.flush();
        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<Character> findPage(String nameQuery, int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("Page index cannot be negative");
        }
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("Page size must be between 1 and 100");
        }
        Pageable pageable = PageRequest.of(page, size, Sort.by("id").ascending());
        Page<CharacterEntity> entityPage = (nameQuery == null || nameQuery.isBlank())
            ? repository.findAll(pageable)
            : repository.findByNameContainingIgnoreCase(nameQuery.trim(), pageable);
        List<Character> items = entityPage.getContent().stream().map(this::toDomain).toList();
        return new PageResult<>(items, entityPage.getNumber(), entityPage.getSize(), entityPage.getTotalElements(), entityPage.getTotalPages());
    }

    private void evictCharacterCache(String characterId) {
        if (cacheManager != null && characterId != null) {
            try {
                Cache cache = cacheManager.getCache("characters");
                // Unwrap TransactionAwareCacheDecorator so eviction executes immediately
                // even when the surrounding transaction is about to roll back.
                if (cache instanceof TransactionAwareCacheDecorator decorator) {
                    cache = decorator.getTargetCache();
                }
                if (cache != null) {
                    cache.evictIfPresent(characterId);
                }
            } catch (RuntimeException cacheEx) {
                log.warn("Failed to evict character '{}' from cache during rollback: {}", characterId, cacheEx.getMessage());
            }
        }
    }

    private CharacterEntity toEntity(Character domain) {
        CharacterEntity entity = new CharacterEntity();
        entity.setId(domain.getId());
        entity.setVersion(domain.getVersion());
        entity.setName(domain.getName());
        entity.setLevel(domain.getLevel());
        
        entity.setBaseStr(domain.getBaseAttribute(StatType.STRENGTH));
        entity.setBaseDex(domain.getBaseAttribute(StatType.DEXTERITY));
        entity.setBaseCon(domain.getBaseAttribute(StatType.CONSTITUTION));
        entity.setBaseInt(domain.getBaseAttribute(StatType.INTELLIGENCE));
        entity.setBaseWis(domain.getBaseAttribute(StatType.WISDOM));
        entity.setBaseCha(domain.getBaseAttribute(StatType.CHARISMA));
        
        entity.setBaseHitPoints(domain.getBaseHitPoints());
        entity.setBaseAttackBonus(domain.getBaseAttackBonusRaw());
        entity.setBaseFortitude(domain.getBaseSave(StatType.FORTITUDE));
        entity.setBaseReflex(domain.getBaseSave(StatType.REFLEX));
        entity.setBaseWill(domain.getBaseSave(StatType.WILL));
        
        entity.setCurrentDamage(domain.getCurrentDamage());
        
        entity.setStandardUsed(domain.getTurnState().isStandardUsed());
        entity.setMoveUsed(domain.getTurnState().isMoveUsed());
        entity.setSwiftUsed(domain.getTurnState().isSwiftUsed());

        // Map spellcasting if exists
        if (domain.getSpellcastingFeature() != null) {
            SpellcastingFeature sf = domain.getSpellcastingFeature();
            entity.setSpellcastingCasterLevel(sf.getCasterLevel());
            entity.setSpellcastingAttribute(sf.getCastingAttribute().name());
            
            List<String> maxSlots = new ArrayList<>();
            List<String> remainingSlots = new ArrayList<>();
            for (int i = 0; i <= 9; i++) {
                maxSlots.add(String.valueOf(sf.getMaxSlots(i)));
                remainingSlots.add(String.valueOf(sf.getRemainingSlots(i)));
            }
            entity.setSpellcastingMaxSlots(String.join(",", maxSlots));
            entity.setSpellcastingRemainingSlots(String.join(",", remainingSlots));
        } else {
            entity.setSpellcastingCasterLevel(null);
            entity.setSpellcastingAttribute(null);
            entity.setSpellcastingMaxSlots(null);
            entity.setSpellcastingRemainingSlots(null);
        }

        // Map equipped items
        for (EquippableItem item : domain.getEquippedItems()) {
            try {
                String json = objectMapper.writeValueAsString(item.modifiers());
                entity.addEquippedItem(new CharacterEquippedItemEntity(entity, item.id(), item.name(), json));
            } catch (JsonProcessingException e) {
                throw new RuntimeException("Failed to serialize item modifiers for: " + item.id(), e);
            }
        }

        // Map conditions
        for (Condition cond : domain.getActiveConditions()) {
            try {
                String json = objectMapper.writeValueAsString(cond.modifiers());
                entity.addActiveCondition(new CharacterActiveConditionEntity(
                    entity,
                    cond.id(),
                    cond.name(),
                    json,
                    cond.durationRounds(),
                    cond.stackingGroup()
                ));
            } catch (JsonProcessingException e) {
                throw new RuntimeException("Failed to serialize condition modifiers for: " + cond.id(), e);
            }
        }

        // Map equipped weapons
        for (Weapon weapon : domain.getEquippedWeapons()) {
            try {
                String json = objectMapper.writeValueAsString(weapon.modifiers());
                entity.addEquippedWeapon(new CharacterEquippedWeaponEntity(
                    entity,
                    weapon.id(),
                    weapon.name(),
                    weapon.type().name(),
                    json,
                    weapon.damageRoll().toString(),
                    weapon.criticalThreatMin(),
                    weapon.criticalMultiplier()
                ));
            } catch (JsonProcessingException e) {
                throw new RuntimeException("Failed to serialize weapon modifiers for: " + weapon.id(), e);
            }
        }

        // Map equipped armors
        for (Armor armor : domain.getEquippedArmors()) {
            try {
                String json = objectMapper.writeValueAsString(armor.modifiers());
                entity.addEquippedArmor(new CharacterEquippedArmorEntity(
                    entity,
                    armor.id(),
                    armor.name(),
                    json,
                    armor.maxDexterityBonus()
                ));
            } catch (JsonProcessingException e) {
                throw new RuntimeException("Failed to serialize armor modifiers for: " + armor.id(), e);
            }
        }

        return entity;
    }

    private Character toDomain(CharacterEntity entity) {
        Character domain = new Character(
            entity.getId(),
            entity.getName(),
            entity.getLevel(),
            entity.getBaseStr(),
            entity.getBaseDex(),
            entity.getBaseCon(),
            entity.getBaseInt(),
            entity.getBaseWis(),
            entity.getBaseCha(),
            entity.getBaseHitPoints(),
            entity.getBaseAttackBonus(),
            entity.getBaseFortitude(),
            entity.getBaseReflex(),
            entity.getBaseWill()
        );

        JavaType modifiersMapType = objectMapper.getTypeFactory().constructType(
            new com.fasterxml.jackson.core.type.TypeReference<Map<StatType, List<Modifier>>>() {}
        );

        // Equip items back
        for (CharacterEquippedItemEntity itemEntity : entity.getEquippedItems()) {
            try {
                Map<StatType, List<Modifier>> modifiers = objectMapper.readValue(itemEntity.getModifiersJson(), modifiersMapType);
                EquippableItem item = new EquippableItem(itemEntity.getItemId(), itemEntity.getName(), modifiers);
                domain.equip(item);
            } catch (IOException e) {
                throw new RuntimeException("Failed to deserialize item modifiers for: " + itemEntity.getItemId(), e);
            }
        }

        // Apply conditions back
        for (CharacterActiveConditionEntity condEntity : entity.getActiveConditions()) {
            try {
                Map<StatType, List<Modifier>> modifiers = objectMapper.readValue(condEntity.getModifiersJson(), modifiersMapType);
                Condition cond = new Condition(
                    condEntity.getConditionId(),
                    condEntity.getName(),
                    modifiers,
                    condEntity.getDurationRounds(),
                    condEntity.getStackingGroup()
                );
                domain.applyCondition(cond);
            } catch (IOException e) {
                throw new RuntimeException("Failed to deserialize condition modifiers for: " + condEntity.getConditionId(), e);
            }
        }

        // Equip weapons back
        for (CharacterEquippedWeaponEntity weaponEntity : entity.getEquippedWeapons()) {
            try {
                Map<StatType, List<Modifier>> modifiers = objectMapper.readValue(weaponEntity.getModifiersJson(), modifiersMapType);
                DiceRoll damageRoll = DiceRoll.parse(weaponEntity.getDamageRoll());
                WeaponType weaponType = weaponEntity.getType() == null ? WeaponType.MELEE : WeaponType.valueOf(weaponEntity.getType());
                Weapon weapon = new Weapon(
                    weaponEntity.getWeaponId(),
                    weaponEntity.getName(),
                    weaponType,
                    modifiers,
                    damageRoll,
                    weaponEntity.getCriticalThreatMin(),
                    weaponEntity.getCriticalMultiplier()
                );
                domain.equipWeapon(weapon);
            } catch (IOException e) {
                throw new RuntimeException("Failed to deserialize weapon modifiers for: " + weaponEntity.getWeaponId(), e);
            }
        }

        // Equip armors back
        for (CharacterEquippedArmorEntity armorEntity : entity.getEquippedArmors()) {
            try {
                Map<StatType, List<Modifier>> modifiers = objectMapper.readValue(armorEntity.getModifiersJson(), modifiersMapType);
                Armor armor = new Armor(
                    armorEntity.getArmorId(),
                    armorEntity.getName(),
                    modifiers,
                    armorEntity.getMaxDexterityBonus()
                );
                domain.equipArmor(armor);
            } catch (IOException e) {
                throw new RuntimeException("Failed to deserialize armor modifiers for: " + armorEntity.getArmorId(), e);
            }
        }

        // Restore spellcasting feature
        if (entity.getSpellcastingCasterLevel() != null) {
            StatType castingAttribute = StatType.valueOf(entity.getSpellcastingAttribute());
            SpellcastingFeature sf = new SpellcastingFeature(entity.getSpellcastingCasterLevel(), castingAttribute);
            
            String[] maxStr = entity.getSpellcastingMaxSlots().split(",");
            String[] remStr = entity.getSpellcastingRemainingSlots().split(",");
            for (int i = 0; i <= 9; i++) {
                sf.setMaxSlots(i, Integer.parseInt(maxStr[i]));
                sf.setRemainingSlots(i, Integer.parseInt(remStr[i]));
            }
            domain.setSpellcastingFeature(sf);
        }

        // Restore persisted damage directly without re-clamping against current CON modifiers
        domain.restoreCurrentDamage(entity.getCurrentDamage());

        // Restore turn state
        domain.restoreVersion(entity.getVersion());
        domain.getTurnState().restore(entity.isStandardUsed(), entity.isMoveUsed(), entity.isSwiftUsed());

        return domain;
    }
}
