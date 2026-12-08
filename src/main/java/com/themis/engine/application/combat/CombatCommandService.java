package com.themis.engine.application.combat;

import com.themis.engine.application.combat.command.ResolveAttackCommand;
import com.themis.engine.domain.ActionNotAvailableException;
import com.themis.engine.domain.ActionType;
import com.themis.engine.domain.AttackResult;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.CharacterStore;
import com.themis.engine.domain.ResourceNotFoundException;
import com.themis.engine.domain.RuleEngine;
import com.themis.engine.domain.Weapon;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.OptimisticLockException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.retry.RetryContext;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.retry.support.RetrySynchronizationManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.random.RandomGenerator;

/**
 * Service that orchestrates state-changing combat use cases.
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
public class CombatCommandService {

    public static final String METRIC_ATTACK_COUNT = "themis.combat.attack.count";
    public static final String METRIC_ATTACK_TIME = "themis.combat.attack.time";

    private static final Logger log = LoggerFactory.getLogger(CombatCommandService.class);

    private final CharacterStore characterStore;
    private final RuleEngine ruleEngine;
    private final RandomGenerator random;
    private final MeterRegistry meterRegistry;

    public CombatCommandService(
        CharacterStore characterStore,
        RuleEngine ruleEngine,
        RandomGenerator random
    ) {
        this(characterStore, ruleEngine, random, new SimpleMeterRegistry());
    }

    @Autowired
    public CombatCommandService(
        CharacterStore characterStore,
        RuleEngine ruleEngine,
        RandomGenerator random,
        MeterRegistry meterRegistry
    ) {
        this.characterStore = characterStore;
        this.ruleEngine = ruleEngine;
        this.random = random;
        this.meterRegistry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
    }

    private static class ReplayingRandom implements RandomGenerator {
        private final RandomGenerator delegate;
        private final List<Integer> recorded = new ArrayList<>();
        private int index = 0;
        private final boolean replaying;

        public ReplayingRandom(RandomGenerator delegate, boolean replaying) {
            this.delegate = delegate;
            this.replaying = replaying;
        }

        @Override
        public long nextLong() {
            return delegate.nextLong();
        }

        @Override
        public int nextInt(int origin, int bound) {
            if (replaying && index < recorded.size()) {
                return recorded.get(index++);
            }
            int val = delegate.nextInt(origin, bound);
            if (!replaying) {
                recorded.add(val);
            }
            return val;
        }

        public List<Integer> getRecorded() {
            return recorded;
        }

        public void setRecorded(List<Integer> previous) {
            this.recorded.addAll(previous);
        }
    }

    @SuppressWarnings("unchecked")
    public AttackResult resolveAttack(ResolveAttackCommand command) {
        Objects.requireNonNull(command, "Resolve attack command cannot be null");

        String attackerId = command.attackerId();
        String targetId = command.targetId();
        String weaponId = command.weaponId();
        Integer d20Roll = command.d20Roll();

        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "error";

        String prevCharacterId = MDC.get("characterId");
        String prevTargetId = MDC.get("targetId");
        String prevWeaponId = MDC.get("weaponId");
        if (attackerId != null && !attackerId.isBlank()) {
            MDC.put("characterId", attackerId);
        }
        if (targetId != null && !targetId.isBlank()) {
            MDC.put("targetId", targetId);
        }
        if (weaponId != null && !weaponId.isBlank()) {
            MDC.put("weaponId", weaponId);
        }

        try {
            RandomGenerator activeRandom = this.random;
            RetryContext context = RetrySynchronizationManager.getContext();

            if (context != null) {
                List<Integer> previousRolls = (List<Integer>) context.getAttribute("combat.random.rolls");
                if (previousRolls != null) {
                    ReplayingRandom replayer = new ReplayingRandom(this.random, true);
                    replayer.setRecorded(previousRolls);
                    activeRandom = replayer;
                } else {
                    ReplayingRandom recorder = new ReplayingRandom(this.random, false);
                    context.setAttribute("combat.random.rolls", recorder.getRecorded());
                    activeRandom = recorder;
                }
            }

            if (attackerId == null || attackerId.isBlank()) {
                throw new IllegalArgumentException("Attacker ID cannot be null or blank");
            }
            if (targetId == null || targetId.isBlank()) {
                throw new IllegalArgumentException("Target ID cannot be null or blank");
            }
            if (weaponId == null || weaponId.isBlank()) {
                throw new IllegalArgumentException("Weapon ID cannot be null or blank");
            }
            if (d20Roll != null && (d20Roll < 1 || d20Roll > 20)) {
                throw new IllegalArgumentException("d20 roll must be between 1 and 20");
            }

            Character attacker = characterStore.findFreshById(attackerId)
                .orElseThrow(() -> new ResourceNotFoundException("Attacker character not found: " + attackerId));
            Character target = attackerId.equals(targetId)
                ? attacker
                : characterStore.findFreshById(targetId)
                    .orElseThrow(() -> new ResourceNotFoundException("Target character not found: " + targetId));

            Weapon weapon = attacker.getEquippedWeapons().stream()
                .filter(w -> w.id().equals(weaponId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Weapon " + weaponId + " is not equipped on attacker " + attackerId));

            if (!attacker.isConscious() || attacker.isDead()) {
                throw new IllegalStateException("Cannot attack: attacker is unconscious or dead");
            }
            if (!attacker.getTurnState().canConsume(ActionType.STANDARD)) {
                outcome = "action_unavailable";
                log.warn("Attack rejected: standard action already consumed for attacker={}", attackerId);
                throw new ActionNotAvailableException(
                    ActionType.STANDARD,
                    "Cannot attack: standard action already consumed in current turn"
                );
            }

            int roll = d20Roll != null ? d20Roll : activeRandom.nextInt(1, 21);
            AttackResult result = ruleEngine.resolveAttack(attacker, weapon, target, roll, activeRandom);
            attacker.consumeAction(ActionType.STANDARD);

            characterStore.save(attacker);
            if (target != attacker) {
                characterStore.save(target);
            }

            outcome = result.isCritical() ? "critical" : (result.isHit() ? "hit" : "miss");
            log.info(
                "Resolved combat attack: attacker={}, target={}, weapon={}, outcome={}, attackRoll={}, damageDealt={}",
                attackerId, targetId, weaponId, outcome, result.attackRoll(), result.damageDealt()
            );
            return result;
        } finally {
            meterRegistry.counter(METRIC_ATTACK_COUNT, "outcome", outcome).increment();
            sample.stop(meterRegistry.timer(METRIC_ATTACK_TIME, "outcome", outcome));
            restoreMdc("characterId", prevCharacterId);
            restoreMdc("targetId", prevTargetId);
            restoreMdc("weaponId", prevWeaponId);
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
