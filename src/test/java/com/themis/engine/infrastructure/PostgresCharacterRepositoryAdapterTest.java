package com.themis.engine.infrastructure;

import com.themis.engine.IntegrationTest;
import com.themis.engine.domain.Character;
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
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

@IntegrationTest
@Transactional
class PostgresCharacterRepositoryAdapterTest {

    @Autowired
    private CharacterStore characterStore;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired(required = false)
    private CacheManager cacheManager;

    @Test
    void testSaveAndLoadCharacter_PreservesAllDomainState() {
        // 1. Create a character
        Character original = new Character(
            "hero-456",
            "Seoni",
            5,   // Level
            10,  // STR
            14,  // DEX
            12,  // CON
            18,  // INT
            12,  // WIS
            10,  // CHA
            30,  // Base HP
            2,   // Base Attack Bonus
            1,   // Base Fortitude
            1,   // Base Reflex
            4    // Base Will
        );

        // 2. Equip some items
        EquippableItem intelligenceHeadband = new EquippableItem(
            "headband-vast-int",
            "Headband of Vast Intelligence +2",
            Map.of(StatType.INTELLIGENCE, List.of(new Modifier(2, ModifierType.ENHANCEMENT, new ModifierSource("headband-vast-int", "Headband of Vast Intelligence +2", SourceType.ITEM))))
        );
        original.equip(intelligenceHeadband);

        EquippableItem cloak = new EquippableItem(
            "cloak-res-2",
            "Cloak of Resistance +2",
            Map.of(
                StatType.FORTITUDE, List.of(new Modifier(2, ModifierType.RESISTANCE, new ModifierSource("cloak-res-2", "Cloak of Resistance +2", SourceType.ITEM))),
                StatType.REFLEX, List.of(new Modifier(2, ModifierType.RESISTANCE, new ModifierSource("cloak-res-2", "Cloak of Resistance +2", SourceType.ITEM))),
                StatType.WILL, List.of(new Modifier(2, ModifierType.RESISTANCE, new ModifierSource("cloak-res-2", "Cloak of Resistance +2", SourceType.ITEM)))
            )
        );
        original.equip(cloak);

        // 3. Apply a condition
        Condition fatigued = new Condition(
            "fatigued-cond",
            "Fatigued",
            Map.of(
                StatType.STRENGTH, List.of(new Modifier(-2, ModifierType.UNTYPED, new ModifierSource("fatigued-cond", "Fatigued", SourceType.CONDITION))),
                StatType.DEXTERITY, List.of(new Modifier(-2, ModifierType.UNTYPED, new ModifierSource("fatigued-cond", "Fatigued", SourceType.CONDITION)))
            )
        );
        original.applyCondition(fatigued);

        // Equip a weapon (Masterwork Dagger: +1 Enhancement to BAB, 1d4 damage, Threat 19, Mult 2)
        Weapon masterworkDagger = new Weapon(
            "mwk-dagger",
            "Masterwork Dagger",
            WeaponType.MELEE,
            Map.of(StatType.BASE_ATTACK_BONUS, List.of(new Modifier(1, ModifierType.ENHANCEMENT, new ModifierSource("mwk-dagger", "Masterwork", SourceType.ITEM)))),
            DiceRoll.parse("1d4"),
            19,
            2
        );
        original.equipWeapon(masterworkDagger);

        // Equip an armor (Mithral Shirt: +4 Armor, max dex 6)
        Armor mithralShirt = new Armor(
            "mithral-shirt",
            "Mithral Shirt",
            Map.of(StatType.ARMOR_CLASS, List.of(new Modifier(4, ModifierType.ARMOR, new ModifierSource("mithral-shirt", "Mithral Shirt", SourceType.ITEM)))),
            6
        );
        original.equipArmor(mithralShirt);

        // 4. Configure spellcasting
        SpellcastingFeature sf = new SpellcastingFeature(5, StatType.INTELLIGENCE);
        sf.setMaxSlots(1, 4);
        sf.setMaxSlots(2, 3);
        sf.restAndRecover();
        sf.consumeSlot(2); // Expend one Level 2 spell slot
        original.setSpellcastingFeature(sf);

        // 5. Apply damage (CON is 12, Level is 5. Max HP = 30 + (1 * 5) = 35. Let's do 10 damage)
        original.damage(10);

        // Verify initial calculations
        // AC: 10 base + 1 dex (fatigued) + 4 armor = 15
        assertEquals(15, original.getArmorClass());
        // INT: Base 18 + Headband 2 = 20 (+5 mod)
        assertEquals(20, original.getAttributeScore(StatType.INTELLIGENCE));
        // Save DC for level 1 spell: 10 + 1 + 5 = 16
        assertEquals(16, original.getSpellSaveDC(1));
        // STR: Base 10 + Fatigued -2 = 8
        assertEquals(8, original.getAttributeScore(StatType.STRENGTH));
        // BAB remains Base 2; weapon enhancement (+1) is scoped to attacks with that weapon
        assertEquals(2, original.getBaseAttackBonus());
        assertEquals(1, original.getAttackBonusWith(masterworkDagger));
        // Max HP: 30 + (Level 5 * CON Mod 1) = 35. Current HP: 35 - 10 = 25
        assertEquals(35, original.getMaxHitPoints());
        assertEquals(25, original.getCurrentHitPoints());
        assertEquals(2, original.getSpellcastingFeature().getRemainingSlots(2));

        // 6. Persist to DB via adapter and evict cache/persistence context to verify true DB reload
        characterStore.save(original);
        evictAndClear("hero-456");

        // 7. Load from DB (exercises LAZY + SUBSELECT loading inside transaction)
        Optional<Character> loadedOpt = characterStore.findById("hero-456");
        assertTrue(loadedOpt.isPresent());
        Character loaded = loadedOpt.get();

        // 8. Assert all fields and calculations match perfectly
        assertEquals(original.getId(), loaded.getId());
        assertEquals(original.getName(), loaded.getName());
        assertEquals(original.getLevel(), loaded.getLevel());

        // Attributes (buffed and debuffed)
        assertEquals(20, loaded.getAttributeScore(StatType.INTELLIGENCE));
        assertEquals(8, loaded.getAttributeScore(StatType.STRENGTH));
        assertEquals(12, loaded.getAttributeScore(StatType.DEXTERITY)); // Dex is 14 - 2 from fatigue = 12

        // Saving throws: Fortitude = Base 1 + Con Mod 1 + Cloak 2 = 4
        assertEquals(4, loaded.getSave(StatType.FORTITUDE));
        // Reflex = Base 1 + Dex Mod 1 (12 Dex is +1) + Cloak 2 = 4
        assertEquals(4, loaded.getSave(StatType.REFLEX));

        // Damage and Hit points
        assertEquals(35, loaded.getMaxHitPoints());
        assertEquals(25, loaded.getCurrentHitPoints());
        assertEquals(10, loaded.getCurrentDamage());

        // Spellcasting Feature
        assertNotNull(loaded.getSpellcastingFeature());
        assertEquals(5, loaded.getSpellcastingFeature().getCasterLevel());
        assertEquals(StatType.INTELLIGENCE, loaded.getSpellcastingFeature().getCastingAttribute());
        assertEquals(16, loaded.getSpellSaveDC(1));
        assertEquals(4, loaded.getSpellcastingFeature().getRemainingSlots(1));
        assertEquals(2, loaded.getSpellcastingFeature().getRemainingSlots(2));

        // Active inventory / condition lists
        assertEquals(2, loaded.getEquippedItems().size());
        assertEquals(1, loaded.getActiveConditions().size());
        assertEquals(1, loaded.getEquippedWeapons().size());
        assertEquals(1, loaded.getEquippedArmors().size());

        Weapon loadedWeapon = loaded.getEquippedWeapons().get(0);
        assertEquals("mwk-dagger", loadedWeapon.id());
        assertEquals("Masterwork Dagger", loadedWeapon.name());
        assertEquals(19, loadedWeapon.criticalThreatMin());
        assertEquals(2, loadedWeapon.criticalMultiplier());
        assertEquals("1d4", loadedWeapon.damageRoll().toString());
        // Verify weapon enhancement modifier is scoped to the loaded weapon without mutating raw BAB
        assertEquals(2, loaded.getBaseAttackBonus());
        assertEquals(1, loaded.getAttackBonusWith(loadedWeapon));

        Armor loadedArmor = loaded.getEquippedArmors().get(0);
        assertEquals("mithral-shirt", loadedArmor.id());
        assertEquals("Mithral Shirt", loadedArmor.name());
        assertEquals(6, loadedArmor.maxDexterityBonus());
        // Verify armor + dex cap on loaded AC
        assertEquals(15, loaded.getArmorClass());
        assertNotNull(loaded.getVersion());
        assertEquals(0L, loaded.getVersion());

        // 9. Sequential updates flush immediately and increment @Version in cache and DB
        loaded.damage(5);
        Character afterFirstUpdate = characterStore.save(loaded);
        assertEquals(1L, afterFirstUpdate.getVersion());
        assertEquals(20, afterFirstUpdate.getCurrentHitPoints());

        Character cachedAfterFirstUpdate = characterStore.findById("hero-456").orElseThrow();
        assertEquals(1L, cachedAfterFirstUpdate.getVersion());

        cachedAfterFirstUpdate.heal(3);
        Character afterSecondUpdate = characterStore.save(cachedAfterFirstUpdate);
        assertEquals(2L, afterSecondUpdate.getVersion());
        assertEquals(23, afterSecondUpdate.getCurrentHitPoints());
    }

    @Test
    void testAddUpdateAndRemoveConditionsAndEquipmentPersistsCleanlyWithoutOrphans() {
        Character hero = new Character(
            "hero-orphan-test",
            "Amiri",
            4,
            18, 14, 14, 10, 12, 10,
            40, 4, 4, 2, 1
        );

        EquippableItem belt = new EquippableItem(
            "belt-str-2",
            "Belt of Giant Strength +2",
            Map.of(StatType.STRENGTH, List.of(new Modifier(2, ModifierType.ENHANCEMENT, new ModifierSource("belt-str-2", "Belt +2", SourceType.ITEM))))
        );
        Weapon greatsword = new Weapon(
            "greatsword-1",
            "Greatsword",
            WeaponType.MELEE,
            Map.of(),
            DiceRoll.parse("2d6"),
            19,
            2
        );
        Armor breastplate = new Armor(
            "breastplate-1",
            "Breastplate",
            Map.of(StatType.ARMOR_CLASS, List.of(new Modifier(6, ModifierType.ARMOR, new ModifierSource("breastplate-1", "Breastplate", SourceType.ITEM)))),
            3
        );
        Condition shaken = new Condition(
            "cond-shaken",
            "Shaken",
            Map.of(StatType.WILL, List.of(new Modifier(-2, ModifierType.MORALE, new ModifierSource("cond-shaken", "Shaken", SourceType.CONDITION)))),
            3,
            "Fear"
        );
        Condition fatigued = new Condition(
            "cond-fatigued",
            "Fatigued",
            Map.of(StatType.STRENGTH, List.of(new Modifier(-2, ModifierType.UNTYPED, new ModifierSource("cond-fatigued", "Fatigued", SourceType.CONDITION)))),
            2,
            null
        );

        hero.equip(belt);
        hero.equipWeapon(greatsword);
        hero.equipArmor(breastplate);
        hero.applyCondition(shaken);
        hero.applyCondition(fatigued);

        Character saved = characterStore.save(hero);
        evictAndClear(saved.getId());

        // Reload fresh from DB and mutate collections: update duration, replace item, remove one condition and armor
        Character reloaded = characterStore.findById(saved.getId()).orElseThrow();
        assertEquals(1, reloaded.getEquippedItems().size());
        assertEquals(1, reloaded.getEquippedWeapons().size());
        assertEquals(1, reloaded.getEquippedArmors().size());
        assertEquals(2, reloaded.getActiveConditions().size());

        reloaded.startTurn(); // decrements durations (shaken -> 2, fatigued -> 1)
        reloaded.removeConditionById("cond-fatigued");
        reloaded.unequipArmorById("breastplate-1");
        reloaded.equip(new EquippableItem(
            "belt-str-2",
            "Belt of Giant Strength +4",
            Map.of(StatType.STRENGTH, List.of(new Modifier(4, ModifierType.ENHANCEMENT, new ModifierSource("belt-str-2", "Belt +4", SourceType.ITEM))))
        ));
        reloaded.equipArmor(new Armor(
            "full-plate-1",
            "Full Plate",
            Map.of(StatType.ARMOR_CLASS, List.of(new Modifier(9, ModifierType.ARMOR, new ModifierSource("full-plate-1", "Full Plate", SourceType.ITEM)))),
            1
        ));

        Character updated = characterStore.save(reloaded);
        evictAndClear(updated.getId());

        Character afterPartialMutation = characterStore.findById(updated.getId()).orElseThrow();
        assertEquals(1, afterPartialMutation.getActiveConditions().size());
        assertEquals("cond-shaken", afterPartialMutation.getActiveConditions().get(0).id());
        assertEquals(2, afterPartialMutation.getActiveConditions().get(0).durationRounds());
        assertEquals("Fear", afterPartialMutation.getActiveConditions().get(0).stackingGroup());
        assertEquals(1, afterPartialMutation.getEquippedItems().size());
        assertEquals("Belt of Giant Strength +4", afterPartialMutation.getEquippedItems().get(0).name());
        assertEquals(22, afterPartialMutation.getAttributeScore(StatType.STRENGTH));
        assertEquals(1, afterPartialMutation.getEquippedArmors().size());
        assertEquals("full-plate-1", afterPartialMutation.getEquippedArmors().get(0).id());
        assertEquals(20, afterPartialMutation.getArmorClass()); // 10 + 1 (capped from +2) + 9

        // Remove all remaining conditions and equipment to verify full orphan removal
        afterPartialMutation.removeConditionById("cond-shaken");
        afterPartialMutation.unequipItemById("belt-str-2");
        afterPartialMutation.unequipWeaponById("greatsword-1");
        afterPartialMutation.unequipArmorById("full-plate-1");

        Character cleared = characterStore.save(afterPartialMutation);
        evictAndClear(cleared.getId());

        Character emptyCollections = characterStore.findById(cleared.getId()).orElseThrow();
        assertTrue(emptyCollections.getActiveConditions().isEmpty());
        assertTrue(emptyCollections.getEquippedItems().isEmpty());
        assertTrue(emptyCollections.getEquippedWeapons().isEmpty());
        assertTrue(emptyCollections.getEquippedArmors().isEmpty());
        assertEquals(18, emptyCollections.getAttributeScore(StatType.STRENGTH));
        assertEquals(12, emptyCollections.getArmorClass()); // 10 + 2 dex
    }

    @Test
    void testFindFreshByIdBypassesStaleCacheAndExistsByIdChecksDatabase() {
        assertFalse(characterStore.existsById("fresh-char-1"));

        Character initial = new Character(
            "fresh-char-1", "Harsk", 2,
            12, 16, 14, 10, 14, 8,
            18, 2, 3, 3, 0
        );
        Character saved = characterStore.save(initial);
        assertTrue(characterStore.existsById("fresh-char-1"));

        // Inject a stale version of the character into the cache to simulate cross-node staleness
        if (cacheManager != null) {
            Cache cache = cacheManager.getCache("characters");
            assertNotNull(cache);
            Character stale = new Character(
                "fresh-char-1", "Stale Cached Name", 2,
                12, 16, 14, 10, 14, 8,
                18, 2, 3, 3, 0
            );
            stale.restoreVersion(0L);
            cache.put("fresh-char-1", stale);
        }

        // Regular cached read sees stale cache entry, while findFreshById reads authoritative DB row
        assertEquals("Stale Cached Name", characterStore.findById("fresh-char-1").orElseThrow().getName());
        Character fresh = characterStore.findFreshById("fresh-char-1").orElseThrow();
        assertEquals("Harsk", fresh.getName());
        assertEquals(saved.getVersion(), fresh.getVersion());

        // Deleting removes from both DB and cache
        assertTrue(characterStore.deleteById("fresh-char-1"));
        assertFalse(characterStore.deleteById("fresh-char-1"));
        assertFalse(characterStore.existsById("fresh-char-1"));
        assertTrue(characterStore.findById("fresh-char-1").isEmpty());
    }

    @Test
    void testReloadPreservesPersistedDamageAfterConstitutionBuffRemoved() {
        // Level 5, base HP 30, CON 10 (+0) -> unbuffed Max HP = 30
        Character hero = new Character(
            "con-loss-hero", "Valeros", 5,
            14, 12, 10, 10, 10, 10,
            30, 5, 4, 2, 1
        );
        EquippableItem conBelt = new EquippableItem(
            "belt-con-4",
            "Belt of Mighty Constitution +4",
            Map.of(StatType.CONSTITUTION, List.of(
                new Modifier(4, ModifierType.ENHANCEMENT, new ModifierSource("belt-con-4", "Belt +4", SourceType.ITEM))
            ))
        );
        hero.equip(conBelt); // Max HP 40, CON 14 -> max damage 54
        hero.damage(50);     // HP -10 (unconscious, not dead)
        hero.unequip(conBelt); // Max HP drops to 30, CON 10 -> HP -20 (dead), currentDamage stays 50

        characterStore.save(hero);
        evictAndClear("con-loss-hero");

        Character reloaded = characterStore.findFreshById("con-loss-hero").orElseThrow();
        assertEquals(50, reloaded.getCurrentDamage());
        assertEquals(-20, reloaded.getCurrentHitPoints());
        assertTrue(reloaded.isDead());
    }

    @Test
    void testChildOnlySaveIncrementsVersionWithoutPostFlushRefreshSelects() {
        Character hero = new Character(
            "sql-budget-hero", "Valeros", 2,
            14, 12, 12, 10, 10, 10,
            16, 2, 3, 1, 0
        );
        Character savedV0 = characterStore.save(hero);
        evictAndClear("sql-budget-hero");

        Character loaded = characterStore.findFreshById("sql-budget-hero").orElseThrow();
        loaded.equip(new EquippableItem("ring-sql", "Ring", Map.of()));

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        try {
            stats.clear();
            Character savedV1 = characterStore.save(loaded);
            assertEquals(1L, savedV1.getVersion());
            // Verify entityManager.refresh() is not re-fetching the entity or its 4 collections after incrementVersion
            assertEquals(0L, stats.getEntityFetchCount());
            assertEquals(0L, stats.getCollectionFetchCount());

            // Subsequent update in the same transaction uses updated version 1 -> 2 cleanly
            savedV1.equip(new EquippableItem("cloak-sql", "Cloak", Map.of()));
            Character savedV2 = characterStore.save(savedV1);
            assertEquals(2L, savedV2.getVersion());
        } finally {
            stats.setStatisticsEnabled(false);
        }
    }

    private void evictAndClear(String characterId) {
        entityManager.flush();
        entityManager.clear();
        if (cacheManager != null) {
            Cache cache = cacheManager.getCache("characters");
            if (cache != null) {
                cache.evictIfPresent(characterId);
            }
        }
    }
}
