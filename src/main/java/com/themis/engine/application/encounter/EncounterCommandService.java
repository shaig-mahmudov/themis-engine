package com.themis.engine.application.encounter;

import com.themis.engine.application.common.ReplayingRandom;
import com.themis.engine.application.encounter.command.AddParticipantCommand;
import com.themis.engine.application.encounter.command.StartEncounterCommand;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.CharacterStore;
import com.themis.engine.domain.CombatantType;
import com.themis.engine.domain.Condition;
import com.themis.engine.domain.Encounter;
import com.themis.engine.domain.EncounterParticipant;
import com.themis.engine.domain.EncounterStatus;
import com.themis.engine.domain.EncounterStore;
import com.themis.engine.domain.PreconditionFailedException;
import com.themis.engine.domain.ResourceNotFoundException;
import com.themis.engine.domain.StatType;
import com.themis.engine.domain.event.ConditionExpiredEvent;
import com.themis.engine.domain.event.DomainEventPublisher;
import com.themis.engine.domain.event.EncounterCompletedEvent;
import com.themis.engine.domain.event.EncounterStartedEvent;
import com.themis.engine.domain.event.TurnAdvancedEvent;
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
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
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
    private final DomainEventPublisher domainEventPublisher;

    public EncounterCommandService(
        EncounterStore encounterStore,
        CharacterStore characterStore,
        RandomGenerator random
    ) {
        this(encounterStore, characterStore, random, new SimpleMeterRegistry(), DomainEventPublisher.NO_OP);
    }

    public EncounterCommandService(
        EncounterStore encounterStore,
        CharacterStore characterStore,
        RandomGenerator random,
        MeterRegistry meterRegistry
    ) {
        this(encounterStore, characterStore, random, meterRegistry, DomainEventPublisher.NO_OP);
    }

    @Autowired
    public EncounterCommandService(
        EncounterStore encounterStore,
        CharacterStore characterStore,
        RandomGenerator random,
        MeterRegistry meterRegistry,
        DomainEventPublisher domainEventPublisher
    ) {
        this.encounterStore = encounterStore;
        this.characterStore = characterStore;
        this.random = random;
        this.meterRegistry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
        this.domainEventPublisher = domainEventPublisher != null ? domainEventPublisher : DomainEventPublisher.NO_OP;
    }

    public Encounter createEncounter(String name) {
        return executeObserved("create", null, null, () -> {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("Encounter name cannot be null or blank");
            }
            String encounterId = UUID.randomUUID().toString();
            MDC.put("encounterId", encounterId);
            Encounter encounter = new Encounter(encounterId, name);
            Encounter saved = encounterStore.save(encounter);
            meterRegistry.counter(METRIC_ENCOUNTER_CREATED).increment();
            log.info("Created encounter: encounterId={}, name={}", saved.getId(), saved.getName());
            return saved;
        });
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

        String mdcCharacterId = (combatantType == CombatantType.CHARACTER && combatantId != null && !combatantId.isBlank())
            ? combatantId
            : null;

        return executeObserved("add_participant", encounterId, mdcCharacterId, () -> {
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
            log.info("Added encounter participant: encounterId={}, combatantId={}, type={}", encounterId, combatantId, combatantType);
            return saved;
        });
    }

    public Encounter removeParticipant(String encounterId, String combatantId) {
        return removeParticipant(encounterId, combatantId, null);
    }

    public Encounter removeParticipant(String encounterId, String combatantId, Long expectedVersion) {
        if (encounterId == null || encounterId.isBlank()) {
            throw new IllegalArgumentException("Encounter ID cannot be null or blank");
        }
        if (combatantId == null || combatantId.isBlank()) {
            throw new IllegalArgumentException("Combatant ID cannot be null or blank");
        }
        return executeObserved("remove_participant", encounterId, null, () -> {
            Encounter encounter = encounterStore.findFreshById(encounterId)
                .orElseThrow(() -> new ResourceNotFoundException("Encounter not found: " + encounterId));
            verifyExpectedVersion(encounter.getVersion(), expectedVersion);

            boolean wasActive = encounter.getStatus() == EncounterStatus.ACTIVE;
            boolean activeChanged = encounter.removeParticipant(combatantId);
            if (activeChanged) {
                triggerStartTurnIfCharacter(encounter);
            }
            Encounter saved = encounterStore.save(encounter);
            if (wasActive && saved.getStatus() == EncounterStatus.COMPLETED) {
                meterRegistry.counter(METRIC_ENCOUNTER_COMPLETED).increment();
                domainEventPublisher.publish(new EncounterCompletedEvent(
                    encounterId,
                    saved.getName(),
                    saved.getCurrentRound(),
                    "ALL_PARTICIPANTS_REMOVED"
                ));
                log.info("Completed encounter after removing final participant: encounterId={}, totalRounds={}", encounterId, saved.getCurrentRound());
            } else {
                if (activeChanged && saved.getStatus() == EncounterStatus.ACTIVE) {
                    saved.getActiveParticipant().ifPresent(active -> domainEventPublisher.publish(
                        new TurnAdvancedEvent(
                            encounterId,
                            saved.getCurrentRound(),
                            active.combatantId(),
                            active.combatantType(),
                            active.name()
                        )
                    ));
                }
                log.info("Removed encounter participant: encounterId={}, combatantId={}, activeChanged={}", encounterId, combatantId, activeChanged);
            }
            return saved;
        });
    }

    public Encounter startEncounter(StartEncounterCommand command) {
        return startEncounter(command, null);
    }

    public Encounter startEncounter(StartEncounterCommand command, Long expectedVersion) {
        Objects.requireNonNull(command, "Start encounter command cannot be null");

        String encounterId = command.encounterId();
        Map<String, Integer> manualRolls = command.manualRolls();

        return executeObserved("start", encounterId, null, () -> {
            Encounter encounter = encounterStore.findFreshById(encounterId)
                .orElseThrow(() -> new ResourceNotFoundException("Encounter not found: " + encounterId));
            verifyExpectedVersion(encounter.getVersion(), expectedVersion);

            Function<String, Integer> dexModLookup = combatantId -> {
                Character character = characterStore.findFreshById(combatantId)
                    .orElseThrow(() -> new ResourceNotFoundException("Character not found: " + combatantId));
                return character.getAttributeModifier(StatType.DEXTERITY);
            };

            RandomGenerator activeRandom = ReplayingRandom.forRetryContext(
                this.random,
                RetrySynchronizationManager.getContext(),
                "encounter.random.rolls"
            );

            encounter.start(manualRolls, activeRandom, dexModLookup);
            triggerStartTurnIfCharacter(encounter);
            Encounter saved = encounterStore.save(encounter);
            meterRegistry.counter(METRIC_ENCOUNTER_STARTED).increment();
            domainEventPublisher.publish(new EncounterStartedEvent(
                encounterId,
                saved.getName(),
                saved.getParticipants().size(),
                saved.getActiveParticipant().map(EncounterParticipant::combatantId).orElse(null)
            ));
            log.info("Started encounter: encounterId={}, participantCount={}", encounterId, saved.getParticipants().size());
            return saved;
        });
    }

    public Encounter nextTurn(String encounterId) {
        return nextTurn(encounterId, null);
    }

    public Encounter nextTurn(String encounterId, Long expectedVersion) {
        return executeObserved("next_turn", encounterId, null, () -> {
            Encounter encounter = encounterStore.findFreshById(encounterId)
                .orElseThrow(() -> new ResourceNotFoundException("Encounter not found: " + encounterId));
            verifyExpectedVersion(encounter.getVersion(), expectedVersion);

            encounter.nextTurn();
            triggerStartTurnIfCharacter(encounter);
            Encounter saved = encounterStore.save(encounter);
            meterRegistry.counter(METRIC_ENCOUNTER_TURN_ADVANCED).increment();
            saved.getActiveParticipant().ifPresent(active -> domainEventPublisher.publish(
                new TurnAdvancedEvent(
                    encounterId,
                    saved.getCurrentRound(),
                    active.combatantId(),
                    active.combatantType(),
                    active.name()
                )
            ));
            log.info(
                "Advanced encounter turn: encounterId={}, round={}, activeParticipant={}",
                encounterId,
                saved.getCurrentRound(),
                saved.getActiveParticipant().map(EncounterParticipant::combatantId).orElse("none")
            );
            return saved;
        });
    }

    public Encounter endEncounter(String encounterId) {
        return endEncounter(encounterId, null);
    }

    public Encounter endEncounter(String encounterId, Long expectedVersion) {
        return executeObserved("end", encounterId, null, () -> {
            Encounter encounter = encounterStore.findFreshById(encounterId)
                .orElseThrow(() -> new ResourceNotFoundException("Encounter not found: " + encounterId));
            verifyExpectedVersion(encounter.getVersion(), expectedVersion);

            encounter.end();
            Encounter saved = encounterStore.save(encounter);
            meterRegistry.counter(METRIC_ENCOUNTER_COMPLETED).increment();
            domainEventPublisher.publish(new EncounterCompletedEvent(
                encounterId,
                saved.getName(),
                saved.getCurrentRound(),
                "EXPLICIT_END"
            ));
            log.info("Completed encounter: encounterId={}, totalRounds={}", encounterId, saved.getCurrentRound());
            return saved;
        });
    }

    public boolean deleteEncounter(String encounterId) {
        return deleteEncounter(encounterId, null);
    }

    public boolean deleteEncounter(String encounterId, Long expectedVersion) {
        if (encounterId == null || encounterId.isBlank()) {
            throw new IllegalArgumentException("Encounter ID cannot be null or blank");
        }
        return executeObserved("delete", encounterId, null, () -> {
            Optional<Encounter> existing = encounterStore.findFreshById(encounterId);
            if (existing.isEmpty()) {
                return false;
            }
            verifyExpectedVersion(existing.get().getVersion(), expectedVersion);
            boolean deleted = encounterStore.deleteById(encounterId);
            if (deleted) {
                log.info("Deleted encounter: encounterId={}", encounterId);
            }
            return deleted;
        });
    }

    private <T> T executeObserved(
        String operation,
        String encounterId,
        String characterId,
        Supplier<T> action
    ) {
        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "error";
        boolean recordFinalMetrics = true;

        String prevEncounterId = MDC.get("encounterId");
        String prevCharacterId = MDC.get("characterId");
        if (encounterId != null && !encounterId.isBlank()) {
            MDC.put("encounterId", encounterId);
        }
        if (characterId != null && !characterId.isBlank()) {
            MDC.put("characterId", characterId);
        }

        RetryContext context = RetrySynchronizationManager.getContext();
        try {
            T result = action.get();
            if (result instanceof Boolean bool) {
                outcome = bool ? "success" : "not_found";
            } else {
                outcome = "success";
            }
            return result;
        } catch (OptimisticLockingFailureException | OptimisticLockException ex) {
            if (isRetryPending(context)) {
                recordFinalMetrics = false;
                recordRetry(operation, context);
            } else {
                outcome = "conflict";
            }
            throw ex;
        } finally {
            if (recordFinalMetrics) {
                sample.stop(meterRegistry.timer(METRIC_ENCOUNTER_TIME, "operation", operation, "outcome", outcome));
            }
            restoreMdc("encounterId", prevEncounterId);
            restoreMdc("characterId", prevCharacterId);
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
                List<Condition> expired = character.startTurnAndCollectExpired();
                Character saved = characterStore.save(character);
                for (Condition cond : expired) {
                    domainEventPublisher.publish(new ConditionExpiredEvent(
                        saved.getId(),
                        encounter.getId(),
                        cond.id(),
                        cond.name(),
                        cond.stackingGroup()
                    ));
                }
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
