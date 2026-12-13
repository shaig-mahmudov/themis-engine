package com.themis.engine.domain;

import java.util.Optional;

/**
 * Outbound port for persisting and retrieving Encounter aggregates.
 */
public interface EncounterStore {
    /**
     * Saves the encounter to the data store.
     */
    Encounter save(Encounter encounter);

    /**
     * Retrieves an encounter by its unique ID (may be served from cache).
     */
    Optional<Encounter> findById(String id);

    /**
     * Retrieves the authoritative, uncached encounter state directly from the
     * backing store for state-changing commands.
     */
    Optional<Encounter> findFreshById(String id);

    /**
     * Deletes an encounter by its unique ID if present.
     *
     * @return true if the encounter existed and was deleted, false otherwise
     */
    boolean deleteById(String id);

    /**
     * Checks whether the given character ID is a participant in any non-completed
     * (PENDING or ACTIVE) encounter.
     */
    boolean existsNonCompletedEncounterWithCharacter(String characterId);

    /**
     * Returns a deterministic page of encounters optionally filtered by {@link EncounterStatus}.
     */
    PageResult<Encounter> findPage(EncounterStatus status, int page, int size);
}
