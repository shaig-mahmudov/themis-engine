package com.themis.engine.application.combat;

import com.themis.engine.application.combat.command.ResolveAttackCommand;
import com.themis.engine.domain.AttackResult;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.CharacterStore;
import com.themis.engine.domain.DiceRoll;
import com.themis.engine.domain.RuleEngine;
import com.themis.engine.domain.Weapon;
import com.themis.engine.domain.WeaponType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.retry.annotation.EnableRetry;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.Map;
import java.util.Optional;
import java.util.random.RandomGenerator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringJUnitConfig(classes = CombatCommandServiceRetryTest.RetryTestConfig.class)
public class CombatCommandServiceRetryTest {

    @Configuration
    @EnableRetry
    static class RetryTestConfig {
        @Bean
        CharacterStore characterStore() {
            return mock(CharacterStore.class);
        }

        @Bean
        RandomGenerator randomGenerator() {
            return mock(RandomGenerator.class);
        }

        @Bean
        RuleEngine ruleEngine() {
            return new RuleEngine();
        }

        @Bean
        SimpleMeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }

        @Bean
        CombatCommandService combatCommandService(
            CharacterStore characterStore,
            RuleEngine ruleEngine,
            RandomGenerator randomGenerator,
            SimpleMeterRegistry meterRegistry
        ) {
            return new CombatCommandService(characterStore, ruleEngine, randomGenerator, meterRegistry);
        }
    }

    @Autowired
    private CombatCommandService combatCommandService;

    @Autowired
    private CharacterStore characterStore;

    @Autowired
    private RandomGenerator randomGenerator;

    @Autowired
    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    void resetMocksAndMetrics() {
        reset(characterStore, randomGenerator);
        meterRegistry.clear();
    }

    @Test
    void shouldRetainRandomResultsAcrossRetriesWithoutDoubleCountingErrorMetrics() {
        Character attacker = new Character("attacker", "Attacker", 1, 14, 10, 10, 10, 10, 10, 10, 1, 0, 0, 0);

        Weapon weapon = new Weapon("weapon", "Longsword", WeaponType.MELEE, Map.of(), DiceRoll.parse("1d8"), 19, 2);
        attacker.equipWeapon(weapon);

        when(characterStore.findFreshById("attacker")).thenAnswer(invocation -> {
            Character freshAttacker = new Character("attacker", "Attacker", 1, 14, 10, 10, 10, 10, 10, 10, 1, 0, 0, 0);
            Weapon w = new Weapon("weapon", "Longsword", WeaponType.MELEE, Map.of(), DiceRoll.parse("1d8"), 19, 2);
            freshAttacker.equipWeapon(w);
            return Optional.of(freshAttacker);
        });
        when(characterStore.findFreshById("target")).thenAnswer(invocation ->
            Optional.of(new Character("target", "Target", 1, 14, 10, 10, 10, 10, 10, 10, 1, 0, 0, 0))
        );

        // Mock random behavior
        when(randomGenerator.nextInt(1, 21)).thenReturn(20).thenReturn(19); // attack roll (20), confirm roll (19)
        when(randomGenerator.nextInt(1, 9)).thenReturn(8).thenReturn(7); // damage rolls for 1d8 (crit x2)

        // Make the first save fail with OptimisticLockingFailureException
        when(characterStore.save(any(Character.class)))
            .thenThrow(new ObjectOptimisticLockingFailureException("test", "test"))
            .thenReturn(attacker);

        AttackResult result = combatCommandService.resolveAttack(
            new ResolveAttackCommand("attacker", "target", "weapon", null)
        );

        // Verify that the result uses the exact random sequence generated once
        assertThat(result.isCritical()).isTrue();
        assertThat(result.attackRoll()).isEqualTo(23); // 20 + 1 (bab) + 2 (str modifier)
        assertThat(result.damageDealt()).isEqualTo(19); // 8 + 2 (str modifier) + 7 + 2 (str modifier)

        // Ensure random generator was invoked exactly 4 times in total
        verify(randomGenerator, times(2)).nextInt(1, 21);
        verify(randomGenerator, times(2)).nextInt(1, 9);

        // Ensure save was called three times (1st failed attacker, 2nd succeeded attacker, 3rd succeeded target)
        verify(characterStore, times(3)).save(any(Character.class));

        // Verify retried attempt incremented retry counter and did NOT double-count outcome=error
        assertThat(meterRegistry.counter(CombatCommandService.METRIC_ATTACK_COUNT, "outcome", "error").count()).isZero();
        assertThat(meterRegistry.counter(CombatCommandService.METRIC_ATTACK_COUNT, "outcome", "critical").count()).isEqualTo(1.0);
        assertThat(meterRegistry.timer(CombatCommandService.METRIC_ATTACK_TIME, "outcome", "critical").count()).isEqualTo(1L);
        assertThat(meterRegistry.counter(
            CombatCommandService.METRIC_OPTIMISTIC_LOCK_RETRY,
            "service", "combat",
            "operation", "resolve_attack"
        ).count()).isEqualTo(1.0);
    }

    @Test
    void shouldRetryCannotAcquireLockExceptionAndReplaySameRandomSequence() {
        Weapon weapon = new Weapon("weapon", "Longsword", WeaponType.MELEE, Map.of(), DiceRoll.parse("1d8"), 19, 2);

        when(characterStore.findFreshById("attacker")).thenAnswer(invocation -> {
            Character freshAttacker = new Character("attacker", "Attacker", 1, 14, 10, 10, 10, 10, 10, 10, 1, 0, 0, 0);
            freshAttacker.equipWeapon(weapon);
            return Optional.of(freshAttacker);
        });
        when(characterStore.findFreshById("target")).thenAnswer(invocation ->
            Optional.of(new Character("target", "Target", 1, 14, 10, 10, 10, 10, 10, 10, 1, 0, 0, 0))
        );

        when(randomGenerator.nextInt(1, 21)).thenReturn(15);
        when(randomGenerator.nextInt(1, 9)).thenReturn(6);

        when(characterStore.save(any(Character.class)))
            .thenThrow(new CannotAcquireLockException("deadlock detected"))
            .thenAnswer(inv -> inv.getArgument(0));

        AttackResult result = combatCommandService.resolveAttack(
            new ResolveAttackCommand("attacker", "target", "weapon", null)
        );

        assertThat(result.isHit()).isTrue();
        assertThat(result.damageDealt()).isEqualTo(8);
        verify(randomGenerator, times(1)).nextInt(1, 21);
        verify(randomGenerator, times(1)).nextInt(1, 9);
        assertThat(meterRegistry.counter(
            CombatCommandService.METRIC_OPTIMISTIC_LOCK_RETRY,
            "service", "combat",
            "operation", "resolve_attack"
        ).count()).isEqualTo(1.0);
        assertThat(meterRegistry.counter(CombatCommandService.METRIC_ATTACK_COUNT, "outcome", "hit").count()).isEqualTo(1.0);
    }
}
