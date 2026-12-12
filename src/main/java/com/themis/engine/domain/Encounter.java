package com.themis.engine.domain;

import java.util.*;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/**
 * Aggregate root representing an active or pending combat encounter.
 */
public class Encounter implements java.io.Serializable {
    private static final long serialVersionUID = 1L;

    private final String id;
    private final String name;
    private Long version;
    private EncounterStatus status;
    private int currentRound;
    private int activeParticipantIndex;
    private List<EncounterParticipant> participants = new ArrayList<>();

    public Encounter(String id, String name) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Encounter ID cannot be null or blank");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Encounter Name cannot be null or blank");
        }
        this.id = id;
        this.name = name;
        this.version = null;
        this.status = EncounterStatus.PENDING;
        this.currentRound = 0;
        this.activeParticipantIndex = 0;
    }

    // Factory method/constructor to restore state from repository
    public Encounter(
        String id,
        String name,
        EncounterStatus status,
        int currentRound,
        int activeParticipantIndex,
        List<EncounterParticipant> participants
    ) {
        this.id = id;
        this.name = name;
        this.version = null;
        this.status = status;
        this.currentRound = currentRound;
        this.activeParticipantIndex = activeParticipantIndex;
        this.participants = new ArrayList<>(participants);
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Long getVersion() {
        return version;
    }

    public void restoreVersion(Long version) {
        if (version != null && version < 0) {
            throw new IllegalArgumentException("Encounter version cannot be negative");
        }
        this.version = version;
    }

    public EncounterStatus getStatus() {
        return status;
    }

    public int getCurrentRound() {
        return currentRound;
    }

    public int getActiveParticipantIndex() {
        return activeParticipantIndex;
    }

    public List<EncounterParticipant> getParticipants() {
        return List.copyOf(participants);
    }

    public void addParticipant(EncounterParticipant participant) {
        if (status != EncounterStatus.PENDING) {
            throw new IllegalStateException("Cannot add participants to an encounter that is " + status);
        }
        if (participants.stream().anyMatch(p -> p.combatantId().equals(participant.combatantId()))) {
            throw new IllegalArgumentException("Participant with ID " + participant.combatantId() + " is already in this encounter");
        }
        participants.add(participant);
    }

    /**
     * Removes a participant from the encounter by combatant ID.
     * Allowed in PENDING and ACTIVE encounters; disallowed in COMPLETED encounters.
     * When removing from an ACTIVE encounter, adjusts the active turn pointer and round
     * as needed, and automatically transitions the encounter to COMPLETED if the final
     * remaining participant is removed (PENDING encounters remain PENDING when emptied).
     *
     * @param combatantId the combatant ID to remove
     * @return true if the active participant changed in an ACTIVE encounter (so the caller
     *         should trigger {@link Character#startTurn()} for the new active participant)
     */
    public boolean removeParticipant(String combatantId) {
        if (combatantId == null || combatantId.isBlank()) {
            throw new IllegalArgumentException("Combatant ID cannot be null or blank");
        }
        if (status == EncounterStatus.COMPLETED) {
            throw new IllegalStateException("Cannot remove participants from a COMPLETED encounter");
        }

        int idx = -1;
        for (int i = 0; i < participants.size(); i++) {
            if (participants.get(i).combatantId().equals(combatantId)) {
                idx = i;
                break;
            }
        }
        if (idx == -1) {
            throw new ResourceNotFoundException("Participant not found in encounter " + id + ": " + combatantId);
        }

        participants.remove(idx);

        if (status != EncounterStatus.ACTIVE) {
            return false;
        }

        if (participants.isEmpty()) {
            activeParticipantIndex = 0;
            status = EncounterStatus.COMPLETED;
            return false;
        }

        if (idx < activeParticipantIndex) {
            activeParticipantIndex--;
            return false;
        }

        if (idx == activeParticipantIndex) {
            if (activeParticipantIndex >= participants.size()) {
                activeParticipantIndex = 0;
                currentRound++;
            }
            return true;
        }

        return false;
    }

    /**
     * Rolls initiative for all participants and transitions status to ACTIVE.
     * Uses optional manual die rolls if supplied, otherwise rolls 1d20.
     */
    public void start(
        Map<String, Integer> manualRolls,
        RandomGenerator random,
        Function<String, Integer> dexModLookup
    ) {
        if (status != EncounterStatus.PENDING) {
            throw new IllegalStateException("Encounter is already " + status);
        }
        if (participants.isEmpty()) {
            throw new IllegalStateException("Cannot start an encounter with no participants");
        }

        List<EncounterParticipant> rolledParticipants = new ArrayList<>();
        for (EncounterParticipant p : participants) {
            int roll;
            if (manualRolls != null && manualRolls.containsKey(p.combatantId())) {
                roll = manualRolls.get(p.combatantId());
                if (roll < 1 || roll > 20) {
                    throw new IllegalArgumentException("Manual initiative roll must be between 1 and 20");
                }
            } else {
                roll = random.nextInt(1, 21);
            }

            int modifier = p.dexterityModifier();
            if (p.combatantType() == CombatantType.CHARACTER && dexModLookup != null) {
                Integer lookedUp = dexModLookup.apply(p.combatantId());
                if (lookedUp != null) {
                    modifier = lookedUp;
                }
            }

            int total = roll + modifier;
            rolledParticipants.add(p.withInitiative(roll, total, modifier));
        }

        // Sort by initiativeTotal desc, then dexterityModifier desc, then combatantId asc (stable tie-breaker)
        rolledParticipants.sort((p1, p2) -> {
            int comp = Integer.compare(p2.initiativeTotal(), p1.initiativeTotal());
            if (comp != 0) return comp;
            
            comp = Integer.compare(p2.dexterityModifier(), p1.dexterityModifier());
            if (comp != 0) return comp;

            return p1.combatantId().compareTo(p2.combatantId());
        });

        this.participants = rolledParticipants;
        this.status = EncounterStatus.ACTIVE;
        this.currentRound = 1;
        this.activeParticipantIndex = 0;
    }

    /**
     * Advances turn to the next participant. If all participants have acted,
     * wraps back to the first participant and increments the current round.
     */
    public void nextTurn() {
        if (status != EncounterStatus.ACTIVE) {
            throw new IllegalStateException("Cannot advance turn: encounter is " + status);
        }
        if (participants.isEmpty()) {
            throw new IllegalStateException("Cannot advance turn: no participants in encounter");
        }

        activeParticipantIndex++;
        if (activeParticipantIndex >= participants.size()) {
            activeParticipantIndex = 0;
            currentRound++;
        }
    }

    public Optional<EncounterParticipant> getActiveParticipant() {
        if (status != EncounterStatus.ACTIVE || participants.isEmpty() || activeParticipantIndex < 0 || activeParticipantIndex >= participants.size()) {
            return Optional.empty();
        }
        return Optional.of(participants.get(activeParticipantIndex));
    }

    public void end() {
        if (status == EncounterStatus.COMPLETED) {
            throw new IllegalStateException("Encounter is already COMPLETED");
        }
        this.status = EncounterStatus.COMPLETED;
    }
}
