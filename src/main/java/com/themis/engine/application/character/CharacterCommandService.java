package com.themis.engine.application.character;

import com.themis.engine.application.character.command.ConfigureSpellcastingCommand;
import com.themis.engine.domain.ActionType;
import com.themis.engine.domain.Armor;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.CharacterStore;
import com.themis.engine.domain.Condition;
import com.themis.engine.domain.EncounterStore;
import com.themis.engine.domain.EquippableItem;
import com.themis.engine.domain.PreconditionFailedException;
import com.themis.engine.domain.ResourceAlreadyExistsException;
import com.themis.engine.domain.ResourceConflictException;
import com.themis.engine.domain.SpellcastingFeature;
import com.themis.engine.domain.StatType;
import com.themis.engine.domain.Weapon;
import com.themis.engine.domain.event.CharacterDamagedEvent;
import com.themis.engine.domain.event.CharacterHealedEvent;
import com.themis.engine.domain.event.CharacterRestedEvent;
import com.themis.engine.domain.event.ConditionAppliedEvent;
import com.themis.engine.domain.event.ConditionExpiredEvent;
import com.themis.engine.domain.event.DomainEventPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.OptimisticLockException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.retry.RetryContext;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.retry.support.RetrySynchronizationManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Service that orchestrates state-changing character use cases.
 */
@Service
@Transactional
@Retryable(
    retryFor = {
        OptimisticLockingFailureException.class,
        ObjectOptimisticLockingFailureException.class,
        OptimisticLockException.class
    },
    maxAttempts = CharacterCommandService.MAX_RETRY_ATTEMPTS,
    backoff = @Backoff(delay = 50, maxDelay = 100, multiplier = 2.0)
)
public class CharacterCommandService {

    public static final int MAX_RETRY_ATTEMPTS = 3;
    public static final String METRIC_CHARACTER_OPERATION_COUNT = "themis.character.operation.count";
    public static final String METRIC_CHARACTER_OPERATION_TIME = "themis.character.operation.time";
    public static final String METRIC_OPTIMISTIC_LOCK_RETRY = "themis.optimistic_lock.retry.count";

    private static final Logger log = LoggerFactory.getLogger(CharacterCommandService.class);

    private final CharacterStore characterStore;
    private final EncounterStore encounterStore;
    private final MeterRegistry meterRegistry;
    private final DomainEventPublisher domainEventPublisher;

    public CharacterCommandService(CharacterStore characterStore) {
        this(characterStore, null, new SimpleMeterRegistry(), DomainEventPublisher.NO_OP);
    }

    public CharacterCommandService(CharacterStore characterStore, MeterRegistry meterRegistry) {
        this(characterStore, null, meterRegistry, DomainEventPublisher.NO_OP);
    }

    public CharacterCommandService(
        CharacterStore characterStore,
        EncounterStore encounterStore,
        MeterRegistry meterRegistry
    ) {
        this(characterStore, encounterStore, meterRegistry, DomainEventPublisher.NO_OP);
    }

    @Autowired
    public CharacterCommandService(
        CharacterStore characterStore,
        EncounterStore encounterStore,
        MeterRegistry meterRegistry,
        DomainEventPublisher domainEventPublisher
    ) {
        this.characterStore = characterStore;
        this.encounterStore = encounterStore;
        this.meterRegistry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
        this.domainEventPublisher = domainEventPublisher != null ? domainEventPublisher : DomainEventPublisher.NO_OP;
    }

    public Character createCharacter(Character character) {
        if (character == null) {
            throw new IllegalArgumentException("Character cannot be null");
        }
        return executeObserved("create", character.getId(), () -> {
            if (characterStore.existsById(character.getId())) {
                throw new ResourceAlreadyExistsException("Character", character.getId());
            }
            Character saved = characterStore.save(character);
            log.info("Created character: characterId={}, name={}, level={}", saved.getId(), saved.getName(), saved.getLevel());
            return saved;
        });
    }

    public boolean deleteCharacter(String id) {
        return deleteCharacter(id, null);
    }

    public boolean deleteCharacter(String id, Long expectedVersion) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Character ID cannot be null or blank");
        }
        return executeObserved("delete", id, () -> {
            Optional<Character> existing = characterStore.findFreshById(id);
            if (existing.isEmpty()) {
                return false;
            }
            verifyExpectedVersion(existing.get().getVersion(), expectedVersion);
            if (encounterStore != null && encounterStore.existsNonCompletedEncounterWithCharacter(id)) {
                throw new ResourceConflictException(
                    "Cannot delete character '" + id + "' while participating in a pending or active encounter. Remove the participant or end the encounter first."
                );
            }
            boolean deleted = characterStore.deleteById(id);
            if (deleted) {
                log.info("Deleted character: characterId={}", id);
            }
            return deleted;
        });
    }

    public Optional<Character> equipItem(String id, EquippableItem item) {
        return equipItem(id, item, null);
    }

    public Optional<Character> equipItem(String id, EquippableItem item, Long expectedVersion) {
        if (item == null) {
            throw new IllegalArgumentException("Item cannot be null");
        }
        return mutateCharacter("equip_item", id, expectedVersion, c -> c.equip(item));
    }

    public Optional<Character> unequipItem(String id, String itemId) {
        return unequipItem(id, itemId, null);
    }

    public Optional<Character> unequipItem(String id, String itemId, Long expectedVersion) {
        if (itemId == null || itemId.isBlank()) {
            throw new IllegalArgumentException("Item ID cannot be null or blank");
        }
        return mutateCharacterIfChanged("unequip_item", id, expectedVersion, c -> c.unequipItemById(itemId));
    }

    public Optional<Character> equipWeapon(String id, Weapon weapon) {
        return equipWeapon(id, weapon, null);
    }

    public Optional<Character> equipWeapon(String id, Weapon weapon, Long expectedVersion) {
        if (weapon == null) {
            throw new IllegalArgumentException("Weapon cannot be null");
        }
        return mutateCharacter("equip_weapon", id, expectedVersion, c -> c.equipWeapon(weapon));
    }

    public Optional<Character> unequipWeapon(String id, String weaponId) {
        return unequipWeapon(id, weaponId, null);
    }

    public Optional<Character> unequipWeapon(String id, String weaponId, Long expectedVersion) {
        if (weaponId == null || weaponId.isBlank()) {
            throw new IllegalArgumentException("Weapon ID cannot be null or blank");
        }
        return mutateCharacterIfChanged("unequip_weapon", id, expectedVersion, c -> c.unequipWeaponById(weaponId));
    }

    public Optional<Character> equipArmor(String id, Armor armor) {
        return equipArmor(id, armor, null);
    }

    public Optional<Character> equipArmor(String id, Armor armor, Long expectedVersion) {
        if (armor == null) {
            throw new IllegalArgumentException("Armor cannot be null");
        }
        return mutateCharacter("equip_armor", id, expectedVersion, c -> c.equipArmor(armor));
    }

    public Optional<Character> unequipArmor(String id, String armorId) {
        return unequipArmor(id, armorId, null);
    }

    public Optional<Character> unequipArmor(String id, String armorId, Long expectedVersion) {
        if (armorId == null || armorId.isBlank()) {
            throw new IllegalArgumentException("Armor ID cannot be null or blank");
        }
        return mutateCharacterIfChanged("unequip_armor", id, expectedVersion, c -> c.unequipArmorById(armorId));
    }

    public Optional<Character> removeCondition(String characterId, String conditionId) {
        return removeCondition(characterId, conditionId, null);
    }

    public Optional<Character> removeCondition(String characterId, String conditionId, Long expectedVersion) {
        if (conditionId == null || conditionId.isBlank()) {
            throw new IllegalArgumentException("conditionId cannot be null or blank");
        }
        return mutateCharacterIfChanged("remove_condition", characterId, expectedVersion, c -> c.removeConditionById(conditionId));
    }

    public Optional<Character> applyCondition(String id, Condition condition) {
        return applyCondition(id, condition, null);
    }

    public Optional<Character> applyCondition(String id, Condition condition, Long expectedVersion) {
        if (condition == null) {
            throw new IllegalArgumentException("Condition cannot be null");
        }
        return mutateCharacter("apply_condition", id, expectedVersion, c -> c.applyCondition(condition))
            .map(saved -> {
                domainEventPublisher.publish(new ConditionAppliedEvent(
                    saved.getId(),
                    condition.id(),
                    condition.name(),
                    condition.durationRounds(),
                    condition.stackingGroup()
                ));
                return saved;
            });
    }

    public Optional<Character> restCharacter(String id) {
        return restCharacter(id, null);
    }

    public Optional<Character> restCharacter(String id, Long expectedVersion) {
        return mutateCharacter("rest", id, expectedVersion, Character::rest)
            .map(saved -> {
                domainEventPublisher.publish(new CharacterRestedEvent(
                    saved.getId(),
                    saved.getCurrentHitPoints()
                ));
                return saved;
            });
    }

    public Optional<Character> damageCharacter(String id, int amount) {
        return damageCharacter(id, amount, null);
    }

    public Optional<Character> damageCharacter(String id, int amount, Long expectedVersion) {
        if (amount < 0) {
            throw new IllegalArgumentException("Damage amount cannot be negative");
        }
        return mutateCharacter("damage", id, expectedVersion, c -> c.damage(amount))
            .map(saved -> {
                domainEventPublisher.publish(new CharacterDamagedEvent(
                    saved.getId(),
                    amount,
                    saved.getCurrentHitPoints(),
                    saved.isConscious(),
                    saved.isDead()
                ));
                return saved;
            });
    }

    public Optional<Character> healCharacter(String id, int amount) {
        return healCharacter(id, amount, null);
    }

    public Optional<Character> healCharacter(String id, int amount, Long expectedVersion) {
        if (amount < 0) {
            throw new IllegalArgumentException("Healing amount cannot be negative");
        }
        return mutateCharacter("heal", id, expectedVersion, c -> c.heal(amount))
            .map(saved -> {
                domainEventPublisher.publish(new CharacterHealedEvent(
                    saved.getId(),
                    amount,
                    saved.getCurrentHitPoints()
                ));
                return saved;
            });
    }

    public Optional<Character> startTurn(String id) {
        return startTurn(id, null);
    }

    public Optional<Character> startTurn(String id, Long expectedVersion) {
        return executeObserved("start_turn", id, () -> characterStore.findFreshById(id).map(c -> {
            verifyExpectedVersion(c.getVersion(), expectedVersion);
            List<Condition> expired = c.startTurnAndCollectExpired();
            Character saved = characterStore.save(c);
            log.info("Updated character: operation=start_turn, characterId={}, version={}", saved.getId(), saved.getVersion());
            for (Condition cond : expired) {
                domainEventPublisher.publish(new ConditionExpiredEvent(
                    saved.getId(),
                    null,
                    cond.id(),
                    cond.name(),
                    cond.stackingGroup()
                ));
            }
            return saved;
        }));
    }

    public Optional<Character> consumeAction(String id, ActionType actionType) {
        return consumeAction(id, actionType, null);
    }

    public Optional<Character> consumeAction(String id, ActionType actionType, Long expectedVersion) {
        if (actionType == null) {
            throw new IllegalArgumentException("Action type cannot be null");
        }
        return mutateCharacter("consume_action", id, expectedVersion, c -> c.consumeAction(actionType));
    }

    public Optional<Character> configureSpellcasting(ConfigureSpellcastingCommand command) {
        return configureSpellcasting(command, null);
    }

    public Optional<Character> configureSpellcasting(ConfigureSpellcastingCommand command, Long expectedVersion) {
        Objects.requireNonNull(command, "Configure spellcasting command cannot be null");

        String id = command.characterId();
        int casterLevel = command.casterLevel();
        StatType castingAttribute = command.castingAttribute();
        List<Integer> maxSlots = command.maxSlots();

        if (castingAttribute == null) {
            throw new IllegalArgumentException("Casting attribute cannot be null");
        }
        if (maxSlots == null || maxSlots.size() != 10) {
            throw new IllegalArgumentException("Max slots must have exactly 10 elements");
        }
        return mutateCharacter("configure_spellcasting", id, expectedVersion, c -> {
            SpellcastingFeature spellcastingFeature = new SpellcastingFeature(casterLevel, castingAttribute);
            for (int i = 0; i <= 9; i++) {
                spellcastingFeature.setMaxSlots(i, maxSlots.get(i));
                spellcastingFeature.setRemainingSlots(i, maxSlots.get(i));
            }
            c.setSpellcastingFeature(spellcastingFeature);
        });
    }

    public Optional<Character> consumeSpellSlot(String id, int spellLevel) {
        return consumeSpellSlot(id, spellLevel, null);
    }

    public Optional<Character> consumeSpellSlot(String id, int spellLevel, Long expectedVersion) {
        return mutateCharacter("consume_spell_slot", id, expectedVersion, c -> c.consumeSpellSlot(spellLevel));
    }

    private Optional<Character> mutateCharacter(
        String operation,
        String id,
        Long expectedVersion,
        Consumer<Character> mutator
    ) {
        return mutateCharacterIfChanged(operation, id, expectedVersion, c -> {
            mutator.accept(c);
            return true;
        });
    }

    private Optional<Character> mutateCharacterIfChanged(
        String operation,
        String id,
        Long expectedVersion,
        Predicate<Character> mutator
    ) {
        return executeObserved(operation, id, () -> characterStore.findFreshById(id).map(c -> {
            verifyExpectedVersion(c.getVersion(), expectedVersion);
            if (!mutator.test(c)) {
                log.debug("Skipped persistence for no-op character update: operation={}, characterId={}, version={}", operation, c.getId(), c.getVersion());
                return c;
            }
            Character saved = characterStore.save(c);
            log.info("Updated character: operation={}, characterId={}, version={}", operation, saved.getId(), saved.getVersion());
            return saved;
        }));
    }

    private <T> T executeObserved(String operation, String characterId, Supplier<T> action) {
        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "error";
        boolean recordFinalMetrics = true;

        String prevCharacterId = MDC.get("characterId");
        if (characterId != null && !characterId.isBlank()) {
            MDC.put("characterId", characterId);
        }

        RetryContext context = RetrySynchronizationManager.getContext();
        try {
            T result = action.get();
            if (result instanceof Optional<?> opt) {
                outcome = opt.isPresent() ? "success" : "not_found";
            } else if (result instanceof Boolean bool) {
                outcome = bool ? "success" : "not_found";
            } else {
                outcome = "success";
            }
            return result;
        } catch (OptimisticLockingFailureException | OptimisticLockException ex) {
            boolean willRetry = context != null && (context.getRetryCount() + 1) < MAX_RETRY_ATTEMPTS;
            if (willRetry) {
                recordFinalMetrics = false;
                meterRegistry.counter(METRIC_OPTIMISTIC_LOCK_RETRY, "service", "character", "operation", operation).increment();
                log.debug("Optimistic lock conflict during character {} (attempt {}), retrying", operation, context.getRetryCount() + 1);
            } else {
                outcome = "conflict";
            }
            throw ex;
        } finally {
            if (recordFinalMetrics) {
                meterRegistry.counter(METRIC_CHARACTER_OPERATION_COUNT, "operation", operation, "outcome", outcome).increment();
                sample.stop(meterRegistry.timer(METRIC_CHARACTER_OPERATION_TIME, "operation", operation, "outcome", outcome));
            }
            restoreMdc("characterId", prevCharacterId);
        }
    }

    private static void verifyExpectedVersion(Long currentVersion, Long expectedVersion) {
        if (expectedVersion != null && !Objects.equals(expectedVersion, currentVersion)) {
            throw new PreconditionFailedException(expectedVersion, currentVersion);
        }
    }

    private static void restoreMdc(String key, String previousValue) {
        if (previousValue == null) {
            MDC.remove(key);
        } else {
            MDC.put(key, previousValue);
        }
    }
}
