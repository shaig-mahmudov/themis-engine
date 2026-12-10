package com.themis.engine.application.encounter;

import com.themis.engine.application.encounter.command.AddParticipantCommand;
import com.themis.engine.application.encounter.command.StartEncounterCommand;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.CharacterStore;
import com.themis.engine.domain.CombatantType;
import com.themis.engine.domain.Encounter;
import com.themis.engine.domain.EncounterParticipant;
import com.themis.engine.domain.EncounterStore;
import com.themis.engine.domain.PreconditionFailedException;
import com.themis.engine.domain.ResourceNotFoundException;
import com.themis.engine.domain.StatType;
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

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/**
 * Service that orchestrates state-changing encounter use cases.
 */
@Service
@Transactional
@Retryable(
    retryFor = {
        OptimisticLockingFailureException.class,
        ObjectOptimisticLockingFailureException.class,
        OptimisticLockException.class
    },
    maxAttempts = EncounterCommandService.MAX_RETRY_ATTEMPTS,
    backoff = @Backoff(delay = 50, maxDelay = 100, multiplier = 2.0)
)
public class EncounterCommandService {

    public static final int MAX_RETRY_ATTEMPTS = 3;
    public static final String METRIC_ENCOUNTER_CREATED = "themis.encounter.created.count";
    public static final String METRIC_ENCOUNTER_STARTED = "themis.encounter.started.count";
    public static final String METRIC_ENCOUNTER_COMPLETED = "themis.encounter.completed.count";
    public static final String METRIC_ENCOUNTER_TURN_ADVANCED = "themis.encounter.turn.advanced.count";
    public static final String METRIC_ENCOUNTER_TIME = "themis.encounter.operation.time";
    public static final String METRIC_OPTIMISTIC_LOCK_RETRY = "themis.optimistic_lock.retry.count";

    private static final Logger log = LoggerFactory.getLogger(EncounterCommandService.class);

    private final EncounterStore encounterStore;
    private final CharacterStore characterStore;
    private final RandomGenerator random;
    private final MeterRegistry meterRegistry;

    public EncounterCommandService(
        EncounterStore encounterStore,
        CharacterStore characterStore,
        RandomGenerator random
    ) {
        this(encounterStore, characterStore, random, new SimpleMeterRegistry());
    }

    @Autowired
    public EncounterCommandService(
        EncounterStore encounterStore,
        CharacterStore characterStore,
        RandomGenerator random,
        MeterRegistry meterRegistry
    ) {
        this.encounterStore = encounterStore;
        this.characterStore = characterStore;
        this.random = random;
        this.meterRegistry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
    }

    public Encounter createEncounter(String name) {
        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "error";
        boolean recordFinalMetrics = true;
        String prevEncounterId = MDC.get("encounterId");
        RetryContext context = RetrySynchronizationManager.getContext();
        try {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("Encounter name cannot be null or blank");
            }
            String encounterId = UUID.randomUUID().toString();
            MDC.put("encounterId", encounterId);
            Encounter encounter = new Encounter(encounterId, name);
            Encounter saved = encounterStore.save(encounter);
            outcome = "success";
            meterRegistry.counter(METRIC_ENCOUNTER_CREATED).increment();
            log.info("Created encounter: encounterId={}, name={}", saved.getId(), saved.getName());
            return saved;
        } catch (OptimisticLockingFailureException | OptimisticLockException ex) {
            if (isRetryPending(context)) {
                recordFinalMetrics = false;
                recordRetry("create", context);
            } else {
                outcome = "conflict";
            }
            throw ex;
        } finally {
            if (recordFinalMetrics) {
                sample.stop(meterRegistry.timer(METRIC_ENCOUNTER_TIME, "operation", "create", "outcome", outcome));
            }
            restoreMdc("encounterId", prevEncounterId);
        }
    }

    public Encounter addParticipant(AddParticipantCommand command) {
        return addParticipant(command, null);
    }

    public Encounter addParticipant(AddParticipantCommand command, Long expectedVersion) {
        Objects.requireNonNull(command, "Add participant command cannot be null");

        String encounterId = command.encounterId();
        String combatantId = command.combatantId();
        CombatantType combatantType = command.combatantType();
        String manualName = command.name();
        Integer manualDexterityModifier = command.dexterityModifier();

        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "error";
        boolean recordFinalMetrics = true;
        String prevEncounterId = MDC.get("encounterId");
        String prevCharacterId = MDC.get("characterId");
        if (encounterId != null && !encounterId.isBlank()) {
            MDC.put("encounterId", encounterId);
        }
        if (combatantType == CombatantType.CHARACTER && combatantId != null && !combatantId.isBlank()) {
            MDC.put("characterId", combatantId);
        }

        RetryContext context = RetrySynchronizationManager.getContext();
        try {
            Encounter encounter = encounterStore.findFreshById(encounterId)
                .orElseThrow(() -> new ResourceNotFoundException("Encounter not found: " + encounterId));
            verifyExpectedVersion(encounter.getVersion(), expectedVersion);

            int dexterityModifier = 0;
            String name = manualName;

            if (combatantType == CombatantType.CHARACTER) {
                Character character = characterStore.findFreshById(combatantId)
                    .orElseThrow(() -> new ResourceNotFoundException("Character not found: " + combatantId));
                dexterityModifier = character.getAttributeModifier(StatType.DEXTERITY);
                name = character.getName();
            } else {
                if (name == null || name.isBlank()) {
                    throw new IllegalArgumentException("Name must be provided for non-character combatants");
                }
                if (manualDexterityModifier != null) {
                    dexterityModifier = manualDexterityModifier;
                }
            }

            EncounterParticipant participant = new EncounterParticipant(
                combatantId,
                combatantType,
                name,
                null,
                null,
                dexterityModifier
            );

            encounter.addParticipant(participant);
            Encounter saved = encounterStore.save(encounter);
            outcome = "success";
            log.info("Added encounter participant: encounterId={}, combatantId={}, type={}", encounterId, combatantId, combatantType);
            return saved;
        } catch (OptimisticLockingFailureException | OptimisticLockException ex) {
            if (isRetryPending(context)) {
                recordFinalMetrics = false;
                recordRetry("add_participant", context);
            } else {
                outcome = "conflict";
            }
            throw ex;
        } finally {
            if (recordFinalMetrics) {
                sample.stop(meterRegistry.timer(METRIC_ENCOUNTER_TIME, "operation", "add_participant", "outcome", outcome));
            }
            restoreMdc("encounterId", prevEncounterId);
            restoreMdc("characterId", prevCharacterId);
        }
    }

    public Encounter startEncounter(StartEncounterCommand command) {
        return startEncounter(command, null);
    }

    public Encounter startEncounter(StartEncounterCommand command, Long expectedVersion) {
        Objects.requireNonNull(command, "Start encounter command cannot be null");

        String encounterId = command.encounterId();
        Map<String, Integer> manualRolls = command.manualRolls();

        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "error";
        boolean recordFinalMetrics = true;
        String prevEncounterId = MDC.get("encounterId");
        if (encounterId != null && !encounterId.isBlank()) {
            MDC.put("encounterId", encounterId);
        }

        RetryContext context = RetrySynchronizationManager.getContext();
        try {
            Encounter encounter = encounterStore.findFreshById(encounterId)
                .orElseThrow(() -> new ResourceNotFoundException("Encounter not found: " + encounterId));
            verifyExpectedVersion(encounter.getVersion(), expectedVersion);

            Function<String, Integer> dexModLookup = combatantId -> {
                Character character = characterStore.findFreshById(combatantId)
                    .orElseThrow(() -> new ResourceNotFoundException("Character not found: " + combatantId));
                return character.getAttributeModifier(StatType.DEXTERITY);
            };

            encounter.start(manualRolls, random, dexModLookup);
            triggerStartTurnIfCharacter(encounter);
            Encounter saved = encounterStore.save(encounter);
            outcome = "success";
            meterRegistry.counter(METRIC_ENCOUNTER_STARTED).increment();
            log.info("Started encounter: encounterId={}, participantCount={}", encounterId, saved.getParticipants().size());
            return saved;
        } catch (OptimisticLockingFailureException | OptimisticLockException ex) {
            if (isRetryPending(context)) {
                recordFinalMetrics = false;
                recordRetry("start", context);
            } else {
                outcome = "conflict";
            }
            throw ex;
        } finally {
            if (recordFinalMetrics) {
                sample.stop(meterRegistry.timer(METRIC_ENCOUNTER_TIME, "operation", "start", "outcome", outcome));
            }
            restoreMdc("encounterId", prevEncounterId);
        }
    }

    public Encounter nextTurn(String encounterId) {
        return nextTurn(encounterId, null);
    }

    public Encounter nextTurn(String encounterId, Long expectedVersion) {
        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "error";
        boolean recordFinalMetrics = true;
        String prevEncounterId = MDC.get("encounterId");
        if (encounterId != null && !encounterId.isBlank()) {
            MDC.put("encounterId", encounterId);
        }

        RetryContext context = RetrySynchronizationManager.getContext();
        try {
            Encounter encounter = encounterStore.findFreshById(encounterId)
                .orElseThrow(() -> new ResourceNotFoundException("Encounter not found: " + encounterId));
            verifyExpectedVersion(encounter.getVersion(), expectedVersion);

            encounter.nextTurn();
            triggerStartTurnIfCharacter(encounter);
            Encounter saved = encounterStore.save(encounter);
            outcome = "success";
            meterRegistry.counter(METRIC_ENCOUNTER_TURN_ADVANCED).increment();
            log.info(
                "Advanced encounter turn: encounterId={}, round={}, activeParticipant={}",
                encounterId,
                saved.getCurrentRound(),
                saved.getActiveParticipant().map(EncounterParticipant::combatantId).orElse("none")
            );
            return saved;
        } catch (OptimisticLockingFailureException | OptimisticLockException ex) {
            if (isRetryPending(context)) {
                recordFinalMetrics = false;
                recordRetry("next_turn", context);
            } else {
                outcome = "conflict";
            }
            throw ex;
        } finally {
            if (recordFinalMetrics) {
                sample.stop(meterRegistry.timer(METRIC_ENCOUNTER_TIME, "operation", "next_turn", "outcome", outcome));
            }
            restoreMdc("encounterId", prevEncounterId);
        }
    }

    public Encounter endEncounter(String encounterId) {
        return endEncounter(encounterId, null);
    }

    public Encounter endEncounter(String encounterId, Long expectedVersion) {
        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "error";
        boolean recordFinalMetrics = true;
        String prevEncounterId = MDC.get("encounterId");
        if (encounterId != null && !encounterId.isBlank()) {
            MDC.put("encounterId", encounterId);
        }

        RetryContext context = RetrySynchronizationManager.getContext();
        try {
            Encounter encounter = encounterStore.findFreshById(encounterId)
                .orElseThrow(() -> new ResourceNotFoundException("Encounter not found: " + encounterId));
            verifyExpectedVersion(encounter.getVersion(), expectedVersion);

            encounter.end();
            Encounter saved = encounterStore.save(encounter);
            outcome = "success";
            meterRegistry.counter(METRIC_ENCOUNTER_COMPLETED).increment();
            log.info("Completed encounter: encounterId={}, totalRounds={}", encounterId, saved.getCurrentRound());
            return saved;
        } catch (OptimisticLockingFailureException | OptimisticLockException ex) {
            if (isRetryPending(context)) {
                recordFinalMetrics = false;
                recordRetry("end", context);
            } else {
                outcome = "conflict";
            }
            throw ex;
        } finally {
            if (recordFinalMetrics) {
                sample.stop(meterRegistry.timer(METRIC_ENCOUNTER_TIME, "operation", "end", "outcome", outcome));
            }
            restoreMdc("encounterId", prevEncounterId);
        }
    }

    public boolean deleteEncounter(String encounterId) {
        return deleteEncounter(encounterId, null);
    }

    public boolean deleteEncounter(String encounterId, Long expectedVersion) {
        if (encounterId == null || encounterId.isBlank()) {
            throw new IllegalArgumentException("Encounter ID cannot be null or blank");
        }
        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "error";
        boolean recordFinalMetrics = true;
        String prevEncounterId = MDC.get("encounterId");
        MDC.put("encounterId", encounterId);
        RetryContext context = RetrySynchronizationManager.getContext();
        try {
            Optional<Encounter> existing = encounterStore.findFreshById(encounterId);
            if (existing.isEmpty()) {
                outcome = "not_found";
                return false;
            }
            verifyExpectedVersion(existing.get().getVersion(), expectedVersion);
            boolean deleted = encounterStore.deleteById(encounterId);
            outcome = deleted ? "success" : "not_found";
            if (deleted) {
                log.info("Deleted encounter: encounterId={}", encounterId);
            }
            return deleted;
        } catch (OptimisticLockingFailureException | OptimisticLockException ex) {
            if (isRetryPending(context)) {
                recordFinalMetrics = false;
                recordRetry("delete", context);
            } else {
                outcome = "conflict";
            }
            throw ex;
        } finally {
            if (recordFinalMetrics) {
                sample.stop(meterRegistry.timer(METRIC_ENCOUNTER_TIME, "operation", "delete", "outcome", outcome));
            }
            restoreMdc("encounterId", prevEncounterId);
        }
    }

    private boolean isRetryPending(RetryContext context) {
        return context != null && (context.getRetryCount() + 1) < MAX_RETRY_ATTEMPTS;
    }

    private void recordRetry(String operation, RetryContext context) {
        meterRegistry.counter(METRIC_OPTIMISTIC_LOCK_RETRY, "service", "encounter", "operation", operation).increment();
        log.debug("Optimistic lock conflict during encounter {} (attempt {}), retrying", operation, context.getRetryCount() + 1);
    }

    private static void verifyExpectedVersion(Long currentVersion, Long expectedVersion) {
        if (expectedVersion != null && !Objects.equals(expectedVersion, currentVersion)) {
            throw new PreconditionFailedException(expectedVersion, currentVersion);
        }
    }

    private void triggerStartTurnIfCharacter(Encounter encounter) {
        Optional<EncounterParticipant> activeParticipant = encounter.getActiveParticipant();
        if (activeParticipant.isPresent() && activeParticipant.get().combatantType() == CombatantType.CHARACTER) {
            String characterId = activeParticipant.get().combatantId();
            String prevCharacterId = MDC.get("characterId");
            MDC.put("characterId", characterId);
            try {
                Character character = characterStore.findFreshById(characterId)
                    .orElseThrow(() -> new ResourceNotFoundException("Active character participant not found in CharacterStore: " + characterId));
                character.startTurn();
                characterStore.save(character);
            } finally {
                restoreMdc("characterId", prevCharacterId);
            }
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
