package com.themis.engine.application.combat;

import com.themis.engine.application.combat.command.ResolveAttackCommand;
import com.themis.engine.domain.ActionNotAvailableException;
import com.themis.engine.domain.ActionType;
import com.themis.engine.domain.AttackResult;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.CharacterStore;
import com.themis.engine.domain.CombatantType;
import com.themis.engine.domain.Encounter;
import com.themis.engine.domain.EncounterParticipant;
import com.themis.engine.domain.EncounterStore;
import com.themis.engine.domain.ResourceNotFoundException;
import com.themis.engine.domain.RuleEngine;
import com.themis.engine.domain.Weapon;
import com.themis.engine.domain.WeaponType;
import com.themis.engine.domain.DiceRoll;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.random.RandomGenerator;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CombatCommandServiceTest {

    @Test
    void failsWithoutSavingWhenAttackerIsMissing() {
        CharacterStore characterStore = mock(CharacterStore.class);
        when(characterStore.findFreshById("missing-attacker")).thenReturn(Optional.empty());
        CombatCommandService service = new CombatCommandService(
            characterStore,
            mock(RuleEngine.class),
            mock(RandomGenerator.class)
        );

        assertThatThrownBy(() -> service.resolveAttack(new ResolveAttackCommand(
            "missing-attacker", "target", "weapon", 10
        )))
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessage("Attacker character not found: missing-attacker");

        verify(characterStore, never()).save(any());
    }

    @Test
    void rejectsNullCommand() {
        CombatCommandService service = new CombatCommandService(
            mock(CharacterStore.class), mock(RuleEngine.class), mock(RandomGenerator.class)
        );

        assertThatThrownBy(() -> service.resolveAttack(null))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("Resolve attack command cannot be null");
    }

    @Test
    void resolvesAttackUsingCommandValuesAndSavesBothCharacters() {
        CharacterStore characterStore = mock(CharacterStore.class);
        RuleEngine ruleEngine = mock(RuleEngine.class);
        RandomGenerator random = mock(RandomGenerator.class);
        Character attacker = character("attacker", "Attacker");
        Character target = character("target", "Target");
        Weapon weapon = new Weapon("weapon", "Longsword", WeaponType.MELEE, java.util.Map.of(), DiceRoll.parse("1d8"), 19, 2);
        attacker.equipWeapon(weapon);
        AttackResult expected = new AttackResult(true, false, 17, 0, 5, "Hit");
        when(characterStore.findFreshById("attacker")).thenReturn(Optional.of(attacker));
        when(characterStore.findFreshById("target")).thenReturn(Optional.of(target));
        when(ruleEngine.evaluateAttack(attacker, weapon, target, 14, random)).thenReturn(expected);

        AttackResult result = new CombatCommandService(characterStore, ruleEngine, random)
            .resolveAttack(new ResolveAttackCommand("attacker", "target", "weapon", 14));

        org.assertj.core.api.Assertions.assertThat(result).isSameAs(expected);
        org.assertj.core.api.Assertions.assertThat(attacker.getTurnState().isStandardUsed()).isTrue();
        org.assertj.core.api.Assertions.assertThat(target.getCurrentDamage()).isEqualTo(5);
        verify(ruleEngine).evaluateAttack(attacker, weapon, target, 14, random);
        verify(characterStore).save(attacker);
        verify(characterStore).save(target);
    }

    @Test
    void rejectsSecondPrimaryAttackInSameTurnWithActionNotAvailableException() {
        CharacterStore characterStore = mock(CharacterStore.class);
        RuleEngine ruleEngine = mock(RuleEngine.class);
        RandomGenerator random = mock(RandomGenerator.class);
        Character attacker = character("attacker", "Attacker");
        Character target = character("target", "Target");
        Weapon weapon = new Weapon("weapon", "Longsword", WeaponType.MELEE, java.util.Map.of(), DiceRoll.parse("1d8"), 19, 2);
        attacker.equipWeapon(weapon);
        attacker.consumeAction(ActionType.STANDARD);
        when(characterStore.findFreshById("attacker")).thenReturn(Optional.of(attacker));
        when(characterStore.findFreshById("target")).thenReturn(Optional.of(target));

        CombatCommandService service = new CombatCommandService(characterStore, ruleEngine, random);

        assertThatThrownBy(() -> service.resolveAttack(new ResolveAttackCommand("attacker", "target", "weapon", 14)))
            .isInstanceOf(ActionNotAvailableException.class)
            .hasMessage("Cannot attack: standard action already consumed in current turn")
            .extracting(ex -> ((ActionNotAvailableException) ex).getActionType())
            .isEqualTo(ActionType.STANDARD);

        verify(ruleEngine, never()).evaluateAttack(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any());
        verify(characterStore, never()).save(any());
    }

    @Test
    void rejectsAttackWhenFullRoundOrDoubleMoveAlreadyConsumedStandardAction() {
        CharacterStore characterStore = mock(CharacterStore.class);
        RuleEngine ruleEngine = mock(RuleEngine.class);
        RandomGenerator random = mock(RandomGenerator.class);
        Character attacker = character("attacker", "Attacker");
        Character target = character("target", "Target");
        Weapon weapon = new Weapon("weapon", "Longsword", WeaponType.MELEE, java.util.Map.of(), DiceRoll.parse("1d8"), 19, 2);
        attacker.equipWeapon(weapon);
        attacker.consumeAction(ActionType.MOVE);
        attacker.consumeAction(ActionType.MOVE); // downgrades standard action
        when(characterStore.findFreshById("attacker")).thenReturn(Optional.of(attacker));
        when(characterStore.findFreshById("target")).thenReturn(Optional.of(target));

        CombatCommandService service = new CombatCommandService(characterStore, ruleEngine, random);

        assertThatThrownBy(() -> service.resolveAttack(new ResolveAttackCommand("attacker", "target", "weapon", 15)))
            .isInstanceOf(ActionNotAvailableException.class);

        verify(characterStore, never()).save(any());
    }

    @Test
    void doesNotConsumeActionWhenRuleEngineThrows() {
        CharacterStore characterStore = mock(CharacterStore.class);
        RuleEngine ruleEngine = mock(RuleEngine.class);
        RandomGenerator random = mock(RandomGenerator.class);
        Character attacker = character("attacker", "Attacker");
        Character target = character("target", "Target");
        Weapon weapon = new Weapon("weapon", "Longsword", WeaponType.MELEE, java.util.Map.of(), DiceRoll.parse("1d8"), 19, 2);
        attacker.equipWeapon(weapon);
        when(characterStore.findFreshById("attacker")).thenReturn(Optional.of(attacker));
        when(characterStore.findFreshById("target")).thenReturn(Optional.of(target));
        when(ruleEngine.evaluateAttack(attacker, weapon, target, 12, random)).thenThrow(new IllegalStateException("Simulated failure"));

        CombatCommandService service = new CombatCommandService(characterStore, ruleEngine, random);

        assertThatThrownBy(() -> service.resolveAttack(new ResolveAttackCommand("attacker", "target", "weapon", 12)))
            .isInstanceOf(IllegalStateException.class);

        org.assertj.core.api.Assertions.assertThat(attacker.getTurnState().isStandardUsed()).isFalse();
        verify(characterStore, never()).save(any());
    }

    @Test
    void allowsLethalSelfAttackWithoutRollingBackActionConsumption() {
        CharacterStore characterStore = mock(CharacterStore.class);
        RandomGenerator random = mock(RandomGenerator.class);
        when(random.nextInt(1, 21)).thenReturn(20); // confirm critical if threatened
        when(random.nextInt(1, 9)).thenReturn(8);  // max 1d8 roll

        Character selfAttacker = new Character("self-hero", "Self Hero", 1, 16, 10, 10, 10, 10, 10, 10, 1, 0, 0, 0);
        Weapon greatsword = new Weapon(
            "gs", "Greatsword +20", WeaponType.MELEE,
            java.util.Map.of(com.themis.engine.domain.StatType.DAMAGE_ROLL, java.util.List.of(
                new com.themis.engine.domain.Modifier(20, com.themis.engine.domain.ModifierType.UNTYPED,
                    new com.themis.engine.domain.ModifierSource("gs", "Greatsword +20", com.themis.engine.domain.SourceType.ITEM))
            )),
            DiceRoll.parse("1d8"), 19, 2
        );
        selfAttacker.equipWeapon(greatsword);
        when(characterStore.findFreshById("self-hero")).thenReturn(Optional.of(selfAttacker));

        CombatCommandService service = new CombatCommandService(characterStore, new RuleEngine(), random);
        AttackResult result = service.resolveAttack(new ResolveAttackCommand("self-hero", "self-hero", "gs", 18));

        org.assertj.core.api.Assertions.assertThat(result.isHit()).isTrue();
        org.assertj.core.api.Assertions.assertThat(result.damageDealt()).isGreaterThanOrEqualTo(20);
        org.assertj.core.api.Assertions.assertThat(selfAttacker.isDead()).isTrue();
        org.assertj.core.api.Assertions.assertThat(selfAttacker.getTurnState().isStandardUsed()).isTrue();
        verify(characterStore).save(selfAttacker);
    }

    @Test
    void savesAttackerAndTargetInCanonicalIdOrderToPreventMutualDeadlocks() {
        CharacterStore characterStore = mock(CharacterStore.class);
        RuleEngine ruleEngine = mock(RuleEngine.class);
        RandomGenerator random = mock(RandomGenerator.class);

        Character alpha = character("alpha", "Alpha");
        Character zeta = character("zeta", "Zeta");
        Weapon weapon = new Weapon("wpn", "Sword", WeaponType.MELEE, java.util.Map.of(), DiceRoll.parse("1d8"), 19, 2);
        alpha.equipWeapon(weapon);
        zeta.equipWeapon(weapon);

        when(characterStore.findFreshById("alpha")).thenReturn(Optional.of(alpha));
        when(characterStore.findFreshById("zeta")).thenReturn(Optional.of(zeta));
        when(ruleEngine.evaluateAttack(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
            .thenReturn(new AttackResult(true, false, 15, 0, 4, "Hit"));

        CombatCommandService service = new CombatCommandService(characterStore, ruleEngine, random);

        // Direction 1: zeta attacks alpha -> must still save alpha before zeta
        service.resolveAttack(new ResolveAttackCommand("zeta", "alpha", "wpn", 14));
        var order1 = inOrder(characterStore);
        order1.verify(characterStore).save(alpha);
        order1.verify(characterStore).save(zeta);

        // Direction 2: alpha attacks zeta -> also saves alpha before zeta
        service.resolveAttack(new ResolveAttackCommand("alpha", "zeta", "wpn", 14));
        var order2 = inOrder(characterStore);
        order2.verify(characterStore).save(alpha);
        order2.verify(characterStore).save(zeta);
    }

    @Test
    void encounterScopedAttackEnforcesActiveStatusMembershipAndTurnOwnership() {
        CharacterStore characterStore = mock(CharacterStore.class);
        EncounterStore encounterStore = mock(EncounterStore.class);
        RuleEngine ruleEngine = mock(RuleEngine.class);
        RandomGenerator random = mock(RandomGenerator.class);

        Character valeros = character("valeros", "Valeros");
        Character goblin = character("goblin", "Goblin");
        Weapon sword = new Weapon("sword", "Longsword", WeaponType.MELEE, java.util.Map.of(), DiceRoll.parse("1d8"), 19, 2);
        valeros.equipWeapon(sword);
        goblin.equipWeapon(sword);

        Encounter encounter = new Encounter("enc-1", "Skirmish");
        encounter.addParticipant(new EncounterParticipant("valeros", CombatantType.CHARACTER, "Valeros", null, null, 2));
        encounter.addParticipant(new EncounterParticipant("goblin", CombatantType.CHARACTER, "Goblin", null, null, 1));

        when(characterStore.findFreshById("valeros")).thenReturn(Optional.of(valeros));
        when(characterStore.findFreshById("goblin")).thenReturn(Optional.of(goblin));
        when(encounterStore.findFreshById("enc-1")).thenReturn(Optional.of(encounter));
        when(ruleEngine.evaluateAttack(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
            .thenReturn(new AttackResult(true, false, 16, 0, 5, "Hit"));

        CombatCommandService service = new CombatCommandService(characterStore, encounterStore, ruleEngine, random, null);

        // 1. PENDING encounter rejects encounter-scoped attack
        assertThatThrownBy(() -> service.resolveAttack(new ResolveAttackCommand("valeros", "goblin", "sword", 14, "enc-1")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("PENDING");

        // Start encounter with valeros first (roll 18 vs 10)
        encounter.start(java.util.Map.of("valeros", 18, "goblin", 10), RandomGenerator.getDefault(), id -> 0);

        // 2. Goblin attacking out of turn fails with ActionNotAvailableException
        assertThatThrownBy(() -> service.resolveAttack(new ResolveAttackCommand("goblin", "valeros", "sword", 14, "enc-1")))
            .isInstanceOf(ActionNotAvailableException.class)
            .hasMessageContaining("Cannot attack out of turn");

        // 3. Outsider target fails with IllegalStateException
        assertThatThrownBy(() -> service.resolveAttack(new ResolveAttackCommand("valeros", "outsider", "sword", 14, "enc-1")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("not a character participant");

        // 4. Active participant Valeros attacking Goblin succeeds
        AttackResult result = service.resolveAttack(new ResolveAttackCommand("valeros", "goblin", "sword", 14, "enc-1"));
        org.assertj.core.api.Assertions.assertThat(result.isHit()).isTrue();
        verify(characterStore).save(goblin);
        verify(characterStore).save(valeros);
    }

    private Character character(String id, String name) {
        return new Character(id, name, 1, 14, 10, 10, 10, 10, 10, 10, 1, 0, 0, 0);
    }
}
