package com.themis.engine.domain;

import org.junit.jupiter.api.Test;
import java.util.HashMap;
import java.util.Map;
import java.util.random.RandomGenerator;
import static org.junit.jupiter.api.Assertions.*;

class EncounterTest {

    @Test
    void testCreateEncounterAndAddParticipants() {
        Encounter encounter = new Encounter("enc-1", "Goblin Ambush");
        assertEquals("enc-1", encounter.getId());
        assertEquals("Goblin Ambush", encounter.getName());
        assertEquals(EncounterStatus.PENDING, encounter.getStatus());

        EncounterParticipant p1 = new EncounterParticipant("c1", CombatantType.CHARACTER, "Valeros", null, null, 2);
        EncounterParticipant p2 = new EncounterParticipant("c2", CombatantType.CHARACTER, "Seoni", null, null, 4);

        encounter.addParticipant(p1);
        encounter.addParticipant(p2);

        assertEquals(2, encounter.getParticipants().size());
        assertTrue(encounter.getParticipants().contains(p1));
        assertTrue(encounter.getParticipants().contains(p2));
    }

    @Test
    void testCannotAddDuplicateParticipant() {
        Encounter encounter = new Encounter("enc-1", "Goblin Ambush");
        EncounterParticipant p1 = new EncounterParticipant("c1", CombatantType.CHARACTER, "Valeros", null, null, 2);
        encounter.addParticipant(p1);

        assertThrows(IllegalArgumentException.class, () -> encounter.addParticipant(p1));
    }

    @Test
    void testStartEncounterHybridInitiativeAndSorting() {
        Encounter encounter = new Encounter("enc-1", "Goblin Ambush");
        EncounterParticipant p1 = new EncounterParticipant("c1", CombatantType.CHARACTER, "Valeros", null, null, 2); // Dex Mod 2
        EncounterParticipant p2 = new EncounterParticipant("c2", CombatantType.CHARACTER, "Seoni", null, null, 4);   // Dex Mod 4
        EncounterParticipant p3 = new EncounterParticipant("c3", CombatantType.CHARACTER, "Harsk", null, null, 3);   // Dex Mod 3

        encounter.addParticipant(p1);
        encounter.addParticipant(p2);
        encounter.addParticipant(p3);

        // Manual roll for Valeros = 10 -> Total = 10 + 2 = 12
        // Manual roll for Seoni = 8 -> Total = 8 + 4 = 12
        // Harsk will be rolled randomly. Let's make random return 15 -> Total = 15 + 3 = 18
        Map<String, Integer> manualRolls = new HashMap<>();
        manualRolls.put("c1", 10);
        manualRolls.put("c2", 8);

        RandomGenerator random = new RandomGenerator() {
            @Override
            public long nextLong() { return 0; }
            @Override
            public int nextInt(int origin, int bound) {
                return 15; // Returns 15 for any random roll
            }
        };

        // Dex mod lookup map
        Map<String, Integer> dexMods = Map.of("c1", 2, "c2", 4, "c3", 3);

        encounter.start(manualRolls, random, dexMods::get);

        assertEquals(EncounterStatus.ACTIVE, encounter.getStatus());
        assertEquals(1, encounter.getCurrentRound());
        assertEquals(0, encounter.getActiveParticipantIndex());

        // Order should be:
        // 1. Harsk (c3): Init Total = 18
        // 2. Seoni (c2): Init Total = 12 (Dex Mod 4 - tie breaker winner)
        // 3. Valeros (c1): Init Total = 12 (Dex Mod 2 - tie breaker loser)
        var sorted = encounter.getParticipants();
        assertEquals("c3", sorted.get(0).combatantId());
        assertEquals("c2", sorted.get(1).combatantId());
        assertEquals("c1", sorted.get(2).combatantId());

        assertEquals(15, sorted.get(0).initiativeRoll());
        assertEquals(18, sorted.get(0).initiativeTotal());

        assertEquals(8, sorted.get(1).initiativeRoll());
        assertEquals(12, sorted.get(1).initiativeTotal());

        assertEquals(10, sorted.get(2).initiativeRoll());
        assertEquals(12, sorted.get(2).initiativeTotal());
    }

    @Test
    void testNextTurnAndRoundProgression() {
        Encounter encounter = new Encounter("enc-1", "Goblin Ambush");
        EncounterParticipant p1 = new EncounterParticipant("c1", CombatantType.CHARACTER, "Valeros", null, null, 2);
        EncounterParticipant p2 = new EncounterParticipant("c2", CombatantType.CHARACTER, "Seoni", null, null, 4);
        encounter.addParticipant(p1);
        encounter.addParticipant(p2);

        Map<String, Integer> manualRolls = Map.of("c1", 10, "c2", 12);
        encounter.start(manualRolls, RandomGenerator.getDefault(), id -> 0);

        // Turn order should be c2 (total 12), then c1 (total 10)
        assertEquals(0, encounter.getActiveParticipantIndex());
        assertEquals("c2", encounter.getActiveParticipant().orElseThrow().combatantId());
        assertEquals(1, encounter.getCurrentRound());

        // Advance to next participant (c1)
        encounter.nextTurn();
        assertEquals(1, encounter.getActiveParticipantIndex());
        assertEquals("c1", encounter.getActiveParticipant().orElseThrow().combatantId());
        assertEquals(1, encounter.getCurrentRound());

        // Advance turn (wraps back to c2, new round)
        encounter.nextTurn();
        assertEquals(0, encounter.getActiveParticipantIndex());
        assertEquals("c2", encounter.getActiveParticipant().orElseThrow().combatantId());
        assertEquals(2, encounter.getCurrentRound());
    }

    @Test
    void testStartEncounterUpdatesCharacterDexterityModifierForTieBreakers() {
        Encounter encounter = new Encounter("enc-tie", "Tie Breaker Test");
        // Added when c1 had Dex mod +1 and c2 had Dex mod +2
        encounter.addParticipant(new EncounterParticipant("c1", CombatantType.CHARACTER, "Valeros", null, null, 1));
        encounter.addParticipant(new EncounterParticipant("c2", CombatantType.CHARACTER, "Seoni", null, null, 2));

        // Before encounter starts, c1 buffs Dexterity to +4!
        // With manual rolls c1=10 (total 14) and c2=12 (total 14), c1 wins the tie-breaker (+4 vs +2).
        Map<String, Integer> manualRolls = Map.of("c1", 10, "c2", 12);
        Map<String, Integer> currentDexMods = Map.of("c1", 4, "c2", 2);

        encounter.start(manualRolls, RandomGenerator.getDefault(), currentDexMods::get);

        var sorted = encounter.getParticipants();
        assertEquals("c1", sorted.get(0).combatantId());
        assertEquals(4, sorted.get(0).dexterityModifier());
        assertEquals("c2", sorted.get(1).combatantId());
        assertEquals(2, sorted.get(1).dexterityModifier());
    }

    @Test
    void testEndEncounter() {
        Encounter encounter = new Encounter("enc-1", "Goblin Ambush");
        encounter.end();
        assertEquals(EncounterStatus.COMPLETED, encounter.getStatus());
    }

    @Test
    void testRemoveParticipantFromPendingActiveAndCompletedEncounters() {
        // PENDING removal
        Encounter pending = new Encounter("enc-pending", "Pending");
        pending.addParticipant(new EncounterParticipant("c1", CombatantType.CHARACTER, "Valeros", null, null, 2));
        pending.addParticipant(new EncounterParticipant("c2", CombatantType.CHARACTER, "Seoni", null, null, 4));
        assertFalse(pending.removeParticipant("c1"));
        assertEquals(1, pending.getParticipants().size());
        assertThrows(ResourceNotFoundException.class, () -> pending.removeParticipant("missing"));

        // ACTIVE removal cases:
        // Sorted order: c3 (18), c2 (14), c1 (10) -> active index 0 (c3)
        Encounter active = new Encounter("enc-active", "Active");
        active.addParticipant(new EncounterParticipant("c1", CombatantType.CHARACTER, "Valeros", null, null, 0));
        active.addParticipant(new EncounterParticipant("c2", CombatantType.CHARACTER, "Seoni", null, null, 0));
        active.addParticipant(new EncounterParticipant("c3", CombatantType.CHARACTER, "Harsk", null, null, 0));
        active.start(Map.of("c3", 18, "c2", 14, "c1", 10), RandomGenerator.getDefault(), id -> 0);

        // Advance to c2 (index 1)
        active.nextTurn();
        assertEquals("c2", active.getActiveParticipant().orElseThrow().combatantId());

        // Remove participant BEFORE active index (c3 at index 0) -> active stays c2 (index shifts to 0)
        assertFalse(active.removeParticipant("c3"));
        assertEquals(0, active.getActiveParticipantIndex());
        assertEquals("c2", active.getActiveParticipant().orElseThrow().combatantId());

        // Add another test encounter with 3 participants to test removing AFTER active index, AT active index mid-round, AT end of round, and last participant
        Encounter active2 = new Encounter("enc-active-2", "Active 2");
        active2.addParticipant(new EncounterParticipant("c1", CombatantType.CHARACTER, "A", null, null, 0));
        active2.addParticipant(new EncounterParticipant("c2", CombatantType.CHARACTER, "B", null, null, 0));
        active2.addParticipant(new EncounterParticipant("c3", CombatantType.CHARACTER, "C", null, null, 0));
        active2.start(Map.of("c1", 18, "c2", 14, "c3", 10), RandomGenerator.getDefault(), id -> 0);

        // Remove after active index (c3 at index 2 while active is c1 at 0)
        assertFalse(active2.removeParticipant("c3"));
        assertEquals(0, active2.getActiveParticipantIndex());
        assertEquals("c1", active2.getActiveParticipant().orElseThrow().combatantId());

        // Remove active participant mid-round (c1 at index 0 -> c2 becomes active at index 0)
        assertTrue(active2.removeParticipant("c1"));
        assertEquals(0, active2.getActiveParticipantIndex());
        assertEquals(1, active2.getCurrentRound());
        assertEquals("c2", active2.getActiveParticipant().orElseThrow().combatantId());

        // Remove last participant -> transitions ACTIVE encounter to COMPLETED
        assertFalse(active2.removeParticipant("c2"));
        assertEquals(0, active2.getActiveParticipantIndex());
        assertEquals(EncounterStatus.COMPLETED, active2.getStatus());
        assertTrue(active2.getActiveParticipant().isEmpty());

        // Removing final participant from PENDING encounter keeps it PENDING
        pending.removeParticipant("c2");
        assertTrue(pending.getParticipants().isEmpty());
        assertEquals(EncounterStatus.PENDING, pending.getStatus());

        // Removing active participant at end of round wraps index to 0 and increments round
        Encounter activeWrap = new Encounter("enc-wrap", "Wrap");
        activeWrap.addParticipant(new EncounterParticipant("c1", CombatantType.CHARACTER, "A", null, null, 0));
        activeWrap.addParticipant(new EncounterParticipant("c2", CombatantType.CHARACTER, "B", null, null, 0));
        activeWrap.start(Map.of("c1", 18, "c2", 10), RandomGenerator.getDefault(), id -> 0);
        activeWrap.nextTurn(); // active is c2 at index 1, round 1
        assertTrue(activeWrap.removeParticipant("c2"));
        assertEquals(0, activeWrap.getActiveParticipantIndex());
        assertEquals(2, activeWrap.getCurrentRound());
        assertEquals("c1", activeWrap.getActiveParticipant().orElseThrow().combatantId());

        // COMPLETED encounter rejects removal
        activeWrap.end();
        assertThrows(IllegalStateException.class, () -> activeWrap.removeParticipant("c1"));
    }
}
