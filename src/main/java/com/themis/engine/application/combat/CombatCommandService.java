package com.themis.engine.application.combat;

import com.themis.engine.application.combat.command.ResolveAttackCommand;
import com.themis.engine.application.common.ReplayingRandom;
import com.themis.engine.domain.ActionNotAvailableException;
import com.themis.engine.domain.ActionType;
import com.themis.engine.domain.AttackResult;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.CharacterStore;
import com.themis.engine.domain.CombatantType;
import com.themis.engine.domain.Encounter;
import com.themis.engine.domain.EncounterParticipant;
import com.themis.engine.domain.EncounterStatus;
import com.themis.engine.domain.EncounterStore;
import com.themis.engine.domain.ResourceNotFoundException;
import com.themis.engine.domain.RuleEngine;
import com.themis.engine.domain.Weapon;
import com.themis.engine.domain.event.AttackResolvedEvent;
import com.themis.engine.domain.event.DomainEventPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.OptimisticLockException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.retry.RetryContext;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.retry.support.RetrySynchronizationManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.random.RandomGenerator;

/**
 * Service that orchestrates state-changing combat use cases.
 */
@Service
@Transactional
@Retryable(
    retryFor = {
        OptimisticLockingFailureException.class,
        ObjectOptimisticLockingFailureException.class,
        OptimisticLockException.class,
        CannotAcquireLockException.class,
        PessimisticLockingFailureException.class
    },
    maxAttempts = CombatCommandService.MAX_RETRY_ATTEMPTS,
    backoff = @Backoff(delay = 50, maxDelay = 100, multiplier = 2.0)
)
public class CombatCommandService {

    public static final int MAX_RETRY_ATTEMPTS = 3;
    public static final String METRIC_ATTACK_COUNT = "themis.combat.attack.count";
    public static final String METRIC_ATTACK_TIME = "themis.combat.attack.time";
    public static final String METRIC_OPTIMISTIC_LOCK_RETRY = "themis.optimistic_lock.retry.count";

    private static final Logger log = LoggerFactory.getLogger(CombatCommandService.class);

    private final CharacterStore characterStore;
    private final EncounterStore encounterStore;
    private final RuleEngine ruleEngine;
    private final RandomGenerator random;
    private final MeterRegistry meterRegistry;
    private final DomainEventPublisher domainEventPublisher;

    public CombatCommandService(
        CharacterStore characterStore,
        RuleEngine ruleEngine,
        RandomGenerator random
    ) {
        this(characterStore, null, ruleEngine, random, new SimpleMeterRegistry(), DomainEventPublisher.NO_OP);
    }

    public CombatCommandService(
        CharacterStore characterStore,
        RuleEngine ruleEngine,
        RandomGenerator random,
        MeterRegistry meterRegistry
    ) {
        this(characterStore, null, ruleEngine, random, meterRegistry, DomainEventPublisher.NO_OP);
    }

    public CombatCommandService(
        CharacterStore characterStore,
        EncounterStore encounterStore,
        RuleEngine ruleEngine,
        RandomGenerator random,
        MeterRegistry meterRegistry
    ) {
        this(characterStore, encounterStore, ruleEngine, random, meterRegistry, DomainEventPublisher.NO_OP);
    }

    @Autowired
    public CombatCommandService(
        CharacterStore characterStore,
        EncounterStore encounterStore,
        RuleEngine ruleEngine,
        RandomGenerator random,
        MeterRegistry meterRegistry,
        DomainEventPublisher domainEventPublisher
    ) {
        this.characterStore = characterStore;
        this.encounterStore = encounterStore;
        this.ruleEngine = ruleEngine;
        this.random = random;
        this.meterRegistry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
        this.domainEventPublisher = domainEventPublisher != null ? domainEventPublisher : DomainEventPublisher.NO_OP;
    }

    public AttackResult resolveAttack(ResolveAttackCommand command) {
        Objects.requireNonNull(command, "Resolve attack command cannot be null");

        String attackerId = command.attackerId();
        String targetId = command.targetId();
        String weaponId = command.weaponId();
        Integer d20Roll = command.d20Roll();
        String encounterId = command.encounterId();

        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "error";
        boolean recordFinalMetrics = true;

        String prevCharacterId = MDC.get("characterId");
        String prevTargetId = MDC.get("targetId");
        String prevWeaponId = MDC.get("weaponId");
        String prevEncounterId = MDC.get("encounterId");
        if (attackerId != null && !attackerId.isBlank()) {
            MDC.put("characterId", attackerId);
        }
        if (targetId != null && !targetId.isBlank()) {
            MDC.put("targetId", targetId);
        }
        if (weaponId != null && !weaponId.isBlank()) {
            MDC.put("weaponId", weaponId);
        }
        if (encounterId != null && !encounterId.isBlank()) {
            MDC.put("encounterId", encounterId);
        }

        RetryContext context = RetrySynchronizationManager.getContext();

        try {
            RandomGenerator activeRandom = ReplayingRandom.forRetryContext(this.random, context, "combat.random.rolls");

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
            if (encounterId != null) {
                outcome = validateEncounterContext(encounterId, attackerId, targetId);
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
            AttackResult result = ruleEngine.evaluateAttack(attacker, weapon, target, roll, activeRandom);
            attacker.consumeAction(ActionType.STANDARD);
            if (result.isHit() && result.damageDealt() > 0) {
                target.damage(result.damageDealt());
            }

            // Acquire row UPDATE locks in canonical ID order to prevent AB/BA deadlocks on mutual attacks
            if (target == attacker) {
                characterStore.save(attacker);
            } else if (attacker.getId().compareTo(target.getId()) <= 0) {
                characterStore.save(attacker);
                characterStore.save(target);
            } else {
                characterStore.save(target);
                characterStore.save(attacker);
            }

            outcome = result.isCritical() ? "critical" : (result.isHit() ? "hit" : "miss");
            domainEventPublisher.publish(new AttackResolvedEvent(
                attackerId,
                targetId,
                weaponId,
                encounterId,
                result.isHit(),
                result.isCritical(),
                result.attackRoll(),
                result.confirmationRoll(),
                result.damageDealt(),
                result.description()
            ));
            log.info(
                "Resolved combat attack: attacker={}, target={}, weapon={}, outcome={}, attackRoll={}, damageDealt={}",
                attackerId, targetId, weaponId, outcome, result.attackRoll(), result.damageDealt()
            );
            return result;
        } catch (ActionNotAvailableException ex) {
            outcome = "action_unavailable";
            throw ex;
        } catch (OptimisticLockingFailureException | OptimisticLockException | PessimisticLockingFailureException ex) {
            boolean willRetry = context != null && (context.getRetryCount() + 1) < MAX_RETRY_ATTEMPTS;
            if (willRetry) {
                recordFinalMetrics = false;
                meterRegistry.counter(METRIC_OPTIMISTIC_LOCK_RETRY, "service", "combat", "operation", "resolve_attack").increment();
                log.debug("Lock conflict during resolveAttack (attempt {}), retrying", context.getRetryCount() + 1);
            } else {
                outcome = "conflict";
            }
            throw ex;
        } finally {
            if (recordFinalMetrics) {
                meterRegistry.counter(METRIC_ATTACK_COUNT, "outcome", outcome).increment();
                sample.stop(meterRegistry.timer(METRIC_ATTACK_TIME, "outcome", outcome));
            }
            restoreMdc("characterId", prevCharacterId);
            restoreMdc("targetId", prevTargetId);
            restoreMdc("weaponId", prevWeaponId);
            restoreMdc("encounterId", prevEncounterId);
        }
    }

    private String validateEncounterContext(String encounterId, String attackerId, String targetId) {
        if (encounterId.isBlank()) {
            throw new IllegalArgumentException("Encounter ID cannot be blank when provided");
        }
        if (encounterStore == null) {
            throw new IllegalStateException("EncounterStore is not configured for encounter-aware combat");
        }
        Encounter encounter = encounterStore.findFreshById(encounterId)
            .orElseThrow(() -> new ResourceNotFoundException("Encounter not found: " + encounterId));

        if (encounter.getStatus() != EncounterStatus.ACTIVE) {
            throw new IllegalStateException(
                "Cannot resolve attack: encounter " + encounterId + " is " + encounter.getStatus()
            );
        }
        boolean attackerInEncounter = encounter.getParticipants().stream()
            .anyMatch(p -> p.combatantType() == CombatantType.CHARACTER && p.combatantId().equals(attackerId));
        if (!attackerInEncounter) {
            throw new IllegalStateException(
                "Attacker " + attackerId + " is not a character participant in encounter " + encounterId
            );
        }
        boolean targetInEncounter = encounter.getParticipants().stream()
            .anyMatch(p -> p.combatantType() == CombatantType.CHARACTER && p.combatantId().equals(targetId));
        if (!targetInEncounter) {
            throw new IllegalStateException(
                "Target " + targetId + " is not a character participant in encounter " + encounterId
            );
        }

        EncounterParticipant active = encounter.getActiveParticipant()
            .orElseThrow(() -> new IllegalStateException("Encounter " + encounterId + " has no active participant"));
        if (active.combatantType() != CombatantType.CHARACTER || !active.combatantId().equals(attackerId)) {
            throw new ActionNotAvailableException(
                ActionType.STANDARD,
                "Cannot attack out of turn: active participant in encounter " + encounterId + " is " + active.combatantId()
            );
        }
        return "error";
    }

    private static void restoreMdc(String key, String previousValue) {
        if (previousValue == null) {
            MDC.remove(key);
        } else {
            MDC.put(key, previousValue);
        }
    }
}
