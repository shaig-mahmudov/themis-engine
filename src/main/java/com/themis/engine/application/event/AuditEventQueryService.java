package com.themis.engine.application.event;

import com.themis.engine.domain.CharacterStore;
import com.themis.engine.domain.EncounterStore;
import com.themis.engine.domain.PageResult;
import com.themis.engine.domain.ResourceNotFoundException;
import com.themis.engine.domain.event.AuditEventRecord;
import com.themis.engine.domain.event.DomainEventStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only query service for retrieving committed domain audit events by encounter or character.
 */
@Service
@Transactional(readOnly = true)
public class AuditEventQueryService {

    private final DomainEventStore domainEventStore;
    private final EncounterStore encounterStore;
    private final CharacterStore characterStore;

    public AuditEventQueryService(
        DomainEventStore domainEventStore,
        EncounterStore encounterStore,
        CharacterStore characterStore
    ) {
        this.domainEventStore = domainEventStore;
        this.encounterStore = encounterStore;
        this.characterStore = characterStore;
    }

    public PageResult<AuditEventRecord> listEncounterEvents(String encounterId, int page, int size) {
        if (encounterId == null || encounterId.isBlank()) {
            throw new IllegalArgumentException("Encounter ID cannot be null or blank");
        }
        validatePagination(page, size);
        encounterStore.findById(encounterId)
            .orElseThrow(() -> new ResourceNotFoundException("Encounter not found: " + encounterId));
        return domainEventStore.findByEncounterId(encounterId, page, size);
    }

    public PageResult<AuditEventRecord> listCharacterEvents(String characterId, int page, int size) {
        if (characterId == null || characterId.isBlank()) {
            throw new IllegalArgumentException("Character ID cannot be null or blank");
        }
        validatePagination(page, size);
        characterStore.findById(characterId)
            .orElseThrow(() -> new ResourceNotFoundException("Character not found: " + characterId));
        return domainEventStore.findByCharacterId(characterId, page, size);
    }

    private static void validatePagination(int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("Page index cannot be negative");
        }
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("Page size must be between 1 and 100");
        }
    }
}
