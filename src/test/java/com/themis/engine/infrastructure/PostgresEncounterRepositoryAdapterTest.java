package com.themis.engine.infrastructure;

import com.themis.engine.IntegrationTest;
import com.themis.engine.domain.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

@IntegrationTest
@Transactional
class PostgresEncounterRepositoryAdapterTest {

    @Autowired
    private EncounterStore encounterStore;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired(required = false)
    private CacheManager cacheManager;

    @Test
    void testSaveAndLoadEncounter_PreservesAllStateFromDatabase() {
        // 1. Create encounter
        Encounter encounter = new Encounter("enc-test-123", "Boss Fight");

        EncounterParticipant p1 = new EncounterParticipant(
            "hero-1",
            CombatantType.CHARACTER,
            "Valeros",
            12,
            14,
            2
        );
        EncounterParticipant p2 = new EncounterParticipant(
            "lair-1",
            CombatantType.LAIR_ACTION,
            "Lair Spike",
            null,
            20,
            0
        );

        encounter.addParticipant(p1);
        encounter.addParticipant(p2);

        // 2. Persist and clear both JPA first-level cache and Spring cache to force real SQL load
        encounterStore.save(encounter);
        evictAndClear("enc-test-123");

        // 3. Load from DB (verifying LAZY + SUBSELECT and @OrderBy("sortOrder ASC"))
        Optional<Encounter> loadedOpt = encounterStore.findById("enc-test-123");
        assertTrue(loadedOpt.isPresent());
        Encounter loaded = loadedOpt.get();

        // 4. Assertions
        assertEquals(encounter.getId(), loaded.getId());
        assertEquals(encounter.getName(), loaded.getName());
        assertEquals(EncounterStatus.PENDING, loaded.getStatus());
        assertEquals(0, loaded.getCurrentRound());
        assertEquals(0, loaded.getActiveParticipantIndex());
        assertEquals(2, loaded.getParticipants().size());

        EncounterParticipant lp1 = loaded.getParticipants().get(0);
        assertEquals("hero-1", lp1.combatantId());
        assertEquals(CombatantType.CHARACTER, lp1.combatantType());
        assertEquals("Valeros", lp1.name());
        assertEquals(12, lp1.initiativeRoll());
        assertEquals(14, lp1.initiativeTotal());
        assertEquals(2, lp1.dexterityModifier());

        EncounterParticipant lp2 = loaded.getParticipants().get(1);
        assertEquals("lair-1", lp2.combatantId());
        assertEquals(CombatantType.LAIR_ACTION, lp2.combatantType());
        assertEquals("Lair Spike", lp2.name());
        assertNull(lp2.initiativeRoll());
        assertEquals(20, lp2.initiativeTotal());
        assertEquals(0, lp2.dexterityModifier());

        // 5. Update state with reordered participants and save again
        Encounter loadedForFight = new Encounter(
            loaded.getId(),
            loaded.getName(),
            EncounterStatus.ACTIVE,
            2,
            1,
            List.of(lp2, lp1) // Sorted: Lair Spike (20), Valeros (14)
        );
        loadedForFight.restoreVersion(loaded.getVersion());

        encounterStore.save(loadedForFight);
        evictAndClear("enc-test-123");

        // Load fresh from DB again to verify participant sort_order persisted properly
        Optional<Encounter> loadedFightOpt = encounterStore.findFreshById("enc-test-123");
        assertTrue(loadedFightOpt.isPresent());
        Encounter loadedFight = loadedFightOpt.get();

        assertEquals(EncounterStatus.ACTIVE, loadedFight.getStatus());
        assertEquals(2, loadedFight.getCurrentRound());
        assertEquals(1, loadedFight.getActiveParticipantIndex());
        assertEquals(2, loadedFight.getParticipants().size());
        assertEquals("lair-1", loadedFight.getParticipants().get(0).combatantId());
        assertEquals("hero-1", loadedFight.getParticipants().get(1).combatantId());
        assertEquals(1L, loadedFight.getVersion());

        // 6. Advance turn and save again to verify consecutive @Version increments
        loadedFight.nextTurn();
        Encounter afterNextTurn = encounterStore.save(loadedFight);
        assertEquals(2L, afterNextTurn.getVersion());
        assertEquals(3, afterNextTurn.getCurrentRound());
        assertEquals(0, afterNextTurn.getActiveParticipantIndex());

        // 7. Delete removes from DB and cache
        assertTrue(encounterStore.deleteById("enc-test-123"));
        assertFalse(encounterStore.deleteById("enc-test-123"));
        assertTrue(encounterStore.findById("enc-test-123").isEmpty());
    }

    @Test
    void testSingleEncounterFetchAndParticipantUpdateAvoidExtraSelectQueries() {
        Encounter encounter = new Encounter("enc-sql-count", "SQL Budget Fight");
        encounter.addParticipant(new EncounterParticipant("hero-a", CombatantType.CHARACTER, "Valeros", 12, 14, 2));
        encounter.addParticipant(new EncounterParticipant("lair-a", CombatantType.LAIR_ACTION, "Trap", 18, 18, 0));
        Encounter saved = encounterStore.save(encounter);
        evictAndClear("enc-sql-count");

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        try {
            stats.clear();
            Encounter loaded = encounterStore.findFreshById("enc-sql-count").orElseThrow();
            assertEquals(2, loaded.getParticipants().size());
            // @EntityGraph fetches Encounter + participants in 1 SQL statement
            assertEquals(1L, stats.getPrepareStatementCount());

            stats.clear();
            // Participant-only change triggers incrementVersion without entityManager.refresh()
            Encounter updated = new Encounter(
                loaded.getId(),
                loaded.getName(),
                loaded.getStatus(),
                loaded.getCurrentRound(),
                loaded.getActiveParticipantIndex(),
                List.of(loaded.getParticipants().get(1))
            );
            updated.restoreVersion(saved.getVersion());
            Encounter afterSave = encounterStore.save(updated);
            assertEquals(1L, afterSave.getVersion());
            assertEquals(1, afterSave.getParticipants().size());
            // Should not trigger extra SELECT refresh after incrementVersion
            assertEquals(0L, stats.getEntityFetchCount());
            assertTrue(stats.getPrepareStatementCount() <= 4L);
        } finally {
            stats.setStatisticsEnabled(false);
        }
    }

    private void evictAndClear(String encounterId) {
        entityManager.flush();
        entityManager.clear();
        if (cacheManager != null) {
            Cache cache = cacheManager.getCache("encounters");
            if (cache != null) {
                cache.evictIfPresent(encounterId);
            }
        }
    }
}
