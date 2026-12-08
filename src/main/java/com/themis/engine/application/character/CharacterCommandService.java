package com.themis.engine.application.character;

import com.themis.engine.application.character.command.ConfigureSpellcastingCommand;
import com.themis.engine.domain.ActionType;
import com.themis.engine.domain.Armor;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.CharacterStore;
import com.themis.engine.domain.Condition;
import com.themis.engine.domain.EquippableItem;
import com.themis.engine.domain.PreconditionFailedException;
import com.themis.engine.domain.ResourceAlreadyExistsException;
import com.themis.engine.domain.SpellcastingFeature;
import com.themis.engine.domain.StatType;
import com.themis.engine.domain.Weapon;
import jakarta.persistence.OptimisticLockException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Service that orchestrates state-changing character use cases.
 */
@Service
@Transactional
@Retryable(
    retryFor = {
        org.springframework.dao.OptimisticLockingFailureException.class,
        ObjectOptimisticLockingFailureException.class,
        OptimisticLockException.class
    },
    maxAttempts = 3,
    backoff = @Backoff(delay = 50, maxDelay = 100, multiplier = 2.0)
)
public class CharacterCommandService {

    private final CharacterStore characterStore;

    public CharacterCommandService(CharacterStore characterStore) {
        this.characterStore = characterStore;
    }

    public Character createCharacter(Character character) {
        if (character == null) {
            throw new IllegalArgumentException("Character cannot be null");
        }
        if (characterStore.existsById(character.getId())) {
            throw new ResourceAlreadyExistsException("Character", character.getId());
        }
        return characterStore.save(character);
    }

    public boolean deleteCharacter(String id) {
        return deleteCharacter(id, null);
    }

    public boolean deleteCharacter(String id, Long expectedVersion) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Character ID cannot be null or blank");
        }
        Optional<Character> existing = characterStore.findFreshById(id);
        if (existing.isEmpty()) {
            return false;
        }
        verifyExpectedVersion(existing.get().getVersion(), expectedVersion);
        return characterStore.deleteById(id);
    }

    public Optional<Character> equipItem(String id, EquippableItem item) {
        return equipItem(id, item, null);
    }

    public Optional<Character> equipItem(String id, EquippableItem item, Long expectedVersion) {
        if (item == null) {
            throw new IllegalArgumentException("Item cannot be null");
        }
        return mutateCharacter(id, expectedVersion, c -> c.equip(item));
    }

    public Optional<Character> unequipItem(String id, String itemId) {
        return unequipItem(id, itemId, null);
    }

    public Optional<Character> unequipItem(String id, String itemId, Long expectedVersion) {
        if (itemId == null || itemId.isBlank()) {
            throw new IllegalArgumentException("Item ID cannot be null or blank");
        }
        return mutateCharacter(id, expectedVersion, c -> c.unequipItemById(itemId));
    }

    public Optional<Character> equipWeapon(String id, Weapon weapon) {
        return equipWeapon(id, weapon, null);
    }

    public Optional<Character> equipWeapon(String id, Weapon weapon, Long expectedVersion) {
        if (weapon == null) {
            throw new IllegalArgumentException("Weapon cannot be null");
        }
        return mutateCharacter(id, expectedVersion, c -> c.equipWeapon(weapon));
    }

    public Optional<Character> unequipWeapon(String id, String weaponId) {
        return unequipWeapon(id, weaponId, null);
    }

    public Optional<Character> unequipWeapon(String id, String weaponId, Long expectedVersion) {
        if (weaponId == null || weaponId.isBlank()) {
            throw new IllegalArgumentException("Weapon ID cannot be null or blank");
        }
        return mutateCharacter(id, expectedVersion, c -> c.unequipWeaponById(weaponId));
    }

    public Optional<Character> equipArmor(String id, Armor armor) {
        return equipArmor(id, armor, null);
    }

    public Optional<Character> equipArmor(String id, Armor armor, Long expectedVersion) {
        if (armor == null) {
            throw new IllegalArgumentException("Armor cannot be null");
        }
        return mutateCharacter(id, expectedVersion, c -> c.equipArmor(armor));
    }

    public Optional<Character> unequipArmor(String id, String armorId) {
        return unequipArmor(id, armorId, null);
    }

    public Optional<Character> unequipArmor(String id, String armorId, Long expectedVersion) {
        if (armorId == null || armorId.isBlank()) {
            throw new IllegalArgumentException("Armor ID cannot be null or blank");
        }
        return mutateCharacter(id, expectedVersion, c -> c.unequipArmorById(armorId));
    }

    public Optional<Character> removeCondition(String characterId, String conditionId) {
        return removeCondition(characterId, conditionId, null);
    }

    public Optional<Character> removeCondition(String characterId, String conditionId, Long expectedVersion) {
        if (conditionId == null || conditionId.isBlank()) {
            throw new IllegalArgumentException("conditionId cannot be null or blank");
        }
        return mutateCharacter(characterId, expectedVersion, c -> c.removeConditionById(conditionId));
    }

    public Optional<Character> applyCondition(String id, Condition condition) {
        return applyCondition(id, condition, null);
    }

    public Optional<Character> applyCondition(String id, Condition condition, Long expectedVersion) {
        if (condition == null) {
            throw new IllegalArgumentException("Condition cannot be null");
        }
        return mutateCharacter(id, expectedVersion, c -> c.applyCondition(condition));
    }

    public Optional<Character> restCharacter(String id) {
        return restCharacter(id, null);
    }

    public Optional<Character> restCharacter(String id, Long expectedVersion) {
        return mutateCharacter(id, expectedVersion, Character::rest);
    }

    public Optional<Character> damageCharacter(String id, int amount) {
        return damageCharacter(id, amount, null);
    }

    public Optional<Character> damageCharacter(String id, int amount, Long expectedVersion) {
        if (amount < 0) {
            throw new IllegalArgumentException("Damage amount cannot be negative");
        }
        return mutateCharacter(id, expectedVersion, c -> c.damage(amount));
    }

    public Optional<Character> healCharacter(String id, int amount) {
        return healCharacter(id, amount, null);
    }

    public Optional<Character> healCharacter(String id, int amount, Long expectedVersion) {
        if (amount < 0) {
            throw new IllegalArgumentException("Healing amount cannot be negative");
        }
        return mutateCharacter(id, expectedVersion, c -> c.heal(amount));
    }

    public Optional<Character> startTurn(String id) {
        return startTurn(id, null);
    }

    public Optional<Character> startTurn(String id, Long expectedVersion) {
        return mutateCharacter(id, expectedVersion, Character::startTurn);
    }

    public Optional<Character> consumeAction(String id, ActionType actionType) {
        return consumeAction(id, actionType, null);
    }

    public Optional<Character> consumeAction(String id, ActionType actionType, Long expectedVersion) {
        if (actionType == null) {
            throw new IllegalArgumentException("Action type cannot be null");
        }
        return mutateCharacter(id, expectedVersion, c -> c.consumeAction(actionType));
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
        return mutateCharacter(id, expectedVersion, c -> {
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
        return mutateCharacter(id, expectedVersion, c -> c.consumeSpellSlot(spellLevel));
    }

    private Optional<Character> mutateCharacter(String id, Long expectedVersion, Consumer<Character> mutator) {
        return characterStore.findFreshById(id).map(c -> {
            verifyExpectedVersion(c.getVersion(), expectedVersion);
            mutator.accept(c);
            return characterStore.save(c);
        });
    }

    private static void verifyExpectedVersion(Long currentVersion, Long expectedVersion) {
        if (expectedVersion != null && !Objects.equals(expectedVersion, currentVersion)) {
            throw new PreconditionFailedException(expectedVersion, currentVersion);
        }
    }
}
