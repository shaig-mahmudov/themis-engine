package com.themis.engine.domain;

import java.util.Optional;

/**
 * Outbound port for persisting and retrieving Character aggregates.
 */
public interface CharacterStore {
    /**
     * Saves the character to the data store.
     */
    Character save(Character character);

    /**
     * Retrieves a character by their unique ID (may be served from cache).
     */
    Optional<Character> findById(String id);

    /**
     * Retrieves the authoritative, uncached character state directly from the
     * backing store for state-changing commands.
     */
    Optional<Character> findFreshById(String id);

    /**
     * Checks whether a character with the given unique ID already exists in the
     * backing store.
     */
    boolean existsById(String id);

    /**
     * Deletes a character by their unique ID if present.
     *
     * @return true if the character existed and was deleted, false otherwise
     */
    boolean deleteById(String id);

    /**
     * Returns a deterministic page of characters optionally filtered by case-insensitive name substring.
     */
    PageResult<Character> findPage(String nameQuery, int page, int size);
}
