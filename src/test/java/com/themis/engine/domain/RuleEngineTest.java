package com.themis.engine.domain;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.random.RandomGenerator;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RuleEngineTest {

    private RuleEngine ruleEngine;
    private Character attacker;
    private Character target;
    private Weapon longsword;

    @BeforeEach
    void setUp() {
        ruleEngine = new RuleEngine();
        
        // Attacker: Level 1, Str 14 (+2), Dex 10 (+0), Base attack bonus +1. Total attack bonus = +3.
        attacker = new Character("attacker", "Attacker", 1, 14, 10, 10, 10, 10, 10, 10, 1, 0, 0, 0);

        // Target: Level 1, AC 15 (base 10 + dex + shield)
        target = new Character("target", "Target", 1, 10, 10, 10, 10, 10, 10, 15, 0, 0, 0, 0);
        target.equip(new EquippableItem("shield", "Shield", 
            Map.of(StatType.ARMOR_CLASS, java.util.List.of(new Modifier(5, ModifierType.SHIELD, new ModifierSource("shield", "Shield", SourceType.ITEM))))));

        // Longsword: 1d8 damage, Threat 19-20, x2 multiplier
        longsword = new Weapon("longsword", "Longsword", WeaponType.MELEE, Map.of(), DiceRoll.parse("1d8"), 19, 2);
    }

    @Test
    void testNormalMiss() {
        var mockRng = mock(RandomGenerator.class);
        // Roll d20 = 10. Total attack = 10 + 1 (BAB) + 2 (Str) = 13. Target AC is 15. -> Miss.
        var result = ruleEngine.resolveAttack(attacker, longsword, target, 10, mockRng);

        assertFalse(result.isHit());
        assertFalse(result.isCritical());
        assertEquals(13, result.attackRoll());
        assertEquals(0, result.damageDealt());
        assertEquals(15, target.getCurrentHitPoints()); // No damage dealt
    }

    @Test
    void testNormalHit() {
        var mockRng = mock(RandomGenerator.class);
        // Roll d20 = 12. Total attack = 12 + 3 = 15. Target AC = 15. -> Hit.
        // Damage roll: 1d8 rolls a 5. Strength mod = +2. Total damage = 7.
        when(mockRng.nextInt(1, 9)).thenReturn(5);

        var result = ruleEngine.resolveAttack(attacker, longsword, target, 12, mockRng);

        assertTrue(result.isHit());
        assertFalse(result.isCritical());
        assertEquals(15, result.attackRoll());
        assertEquals(7, result.damageDealt());
        assertEquals(8, target.getCurrentHitPoints()); // 15 - 7 = 8
    }

    @Test
    void testNatural1AutomaticMiss() {
        var mockRng = mock(RandomGenerator.class);
        // Target AC is 10. Natural 1 always misses even if BAB+Str = +3.
        target = new Character("target", "Target", 1, 10, 10, 10, 10, 10, 10, 10, 0, 0, 0, 0);

        var result = ruleEngine.resolveAttack(attacker, longsword, target, 1, mockRng);
        assertFalse(result.isHit());
        assertEquals(0, result.damageDealt());
    }

    @Test
    void testNatural20AutomaticHit() {
        var mockRng = mock(RandomGenerator.class);
        // Target AC is 100. Natural 20 always hits and threatens critical.
        target = new Character("target", "Target", 1, 10, 10, 10, 10, 10, 10, 10, 0, 0, 0, 0);
        var superAcItem = new EquippableItem("cloak", "Cloak of Invincibility", 
            Map.of(StatType.ARMOR_CLASS, java.util.List.of(new Modifier(90, ModifierType.UNTYPED, new ModifierSource("cloak", "Cloak of Invincibility", SourceType.ITEM)))));
        target.equip(superAcItem);
        assertEquals(100, target.getArmorClass());

        // Confirmation roll: rolls 5. Confirm attack = 5 + 3 = 8. Misses AC 100 -> Critical fails, normal hit!
        // Damage roll rolls 4. Str +2. Damage = 6.
        when(mockRng.nextInt(1, 21)).thenReturn(5); // confirm d20
        when(mockRng.nextInt(1, 9)).thenReturn(4); // damage roll

        var result = ruleEngine.resolveAttack(attacker, longsword, target, 20, mockRng);

        assertTrue(result.isHit());
        assertFalse(result.isCritical());
        assertEquals(6, result.damageDealt());
    }

    @Test
    void testCriticalThreatConfirmed() {
        var mockRng = mock(RandomGenerator.class);
        // Roll d20 = 19. Total attack = 19 + 3 = 22 >= 15 (Hit + Critical Threat!).
        // Confirmation roll d20 = 15. Total confirm = 15 + 3 = 18 >= 15 (Confirmed!).
        // Damage rolls: roll 1 (rolls 4), roll 2 (rolls 6). Str mod (+2) added to both.
        // Total damage = (4 + 2) + (6 + 2) = 14.
        when(mockRng.nextInt(1, 21)).thenReturn(15); // confirm d20
        when(mockRng.nextInt(1, 9)).thenReturn(4, 6); // damage dice rolls

        var result = ruleEngine.resolveAttack(attacker, longsword, target, 19, mockRng);

        assertTrue(result.isHit());
        assertTrue(result.isCritical());
        assertEquals(22, result.attackRoll());
        assertEquals(18, result.confirmationRoll());
        assertEquals(14, result.damageDealt());
        assertEquals(1, target.getCurrentHitPoints()); // 15 - 14 = 1
    }

    @Test
    void testCriticalThreatNotConfirmed() {
        var mockRng = mock(RandomGenerator.class);
        // Roll d20 = 19. Total attack = 22 >= 15 (Hit + Threat).
        // Confirmation roll d20 = 5. Total confirm = 5 + 3 = 8 < 15 (Not Confirmed!).
        // Damage roll: rolls 5. Str mod (+2) added once. Total damage = 7.
        when(mockRng.nextInt(1, 21)).thenReturn(5); // confirm d20
        when(mockRng.nextInt(1, 9)).thenReturn(5); // damage die roll

        var result = ruleEngine.resolveAttack(attacker, longsword, target, 19, mockRng);

        assertTrue(result.isHit());
        assertFalse(result.isCritical());
        assertEquals(7, result.damageDealt());
    }

    @Test
    void testRangedWeaponUsesDexterityForAttackAndNoStrForDamage() {
        // Attacker: Level 1, Str 14 (+2), Dex 16 (+3), BAB +1.
        attacker = new Character("attacker", "Attacker", 1, 14, 16, 10, 10, 10, 10, 10, 1, 0, 0, 0);

        // Shortbow: 1d6 damage, Threat 20, x3 multiplier, Ranged type
        Weapon shortbow = new Weapon("shortbow", "Shortbow", WeaponType.RANGED, Map.of(), DiceRoll.parse("1d6"), 20, 3);
        attacker.equipWeapon(shortbow);

        var mockRng = mock(RandomGenerator.class);
        when(mockRng.nextInt(1, 7)).thenReturn(4); // damage roll

        // Roll d20 = 11. Total attack = 11 + 1 (BAB) + 3 (Dex) = 15. Target AC = 15. -> Hit.
        // Damage: 1d6 rolls 4 + 0 (ranged doesn't add STR modifier to damage) = 4.
        var result = ruleEngine.resolveAttack(attacker, shortbow, target, 11, mockRng);

        assertTrue(result.isHit());
        assertEquals(15, result.attackRoll());
        assertEquals(4, result.damageDealt());
        assertEquals(11, target.getCurrentHitPoints()); // 15 - 4 = 11
    }

    @Test
    void testFinesseWeaponUsesDexterityForAttackAndStrForDamage() {
        // Attacker: Level 1, Str 14 (+2), Dex 16 (+3), BAB +1.
        attacker = new Character("attacker", "Attacker", 1, 14, 16, 10, 10, 10, 10, 10, 1, 0, 0, 0);

        // Rapier: 1d6 damage, Threat 18-20, x2 multiplier, Finesse type
        Weapon rapier = new Weapon("rapier", "Rapier", WeaponType.FINESSE, Map.of(), DiceRoll.parse("1d6"), 18, 2);
        attacker.equipWeapon(rapier);

        var mockRng = mock(RandomGenerator.class);
        when(mockRng.nextInt(1, 7)).thenReturn(3); // damage roll

        // Roll d20 = 11. Total attack = 11 + 1 (BAB) + 3 (Dex) = 15. Target AC = 15. -> Hit.
        // Damage: 1d6 rolls 3 + 2 (STR modifier) = 5.
        var result = ruleEngine.resolveAttack(attacker, rapier, target, 11, mockRng);

        assertTrue(result.isHit());
        assertEquals(15, result.attackRoll());
        assertEquals(5, result.damageDealt());
        assertEquals(10, target.getCurrentHitPoints()); // 15 - 5 = 10
    }

    @Test
    void testWeaponModifiersAreScopedToAttackingWeaponOnly() {
        attacker = new Character("attacker", "Attacker", 1, 14, 14, 10, 10, 10, 10, 10, 1, 0, 0, 0);

        Weapon magicLongsword = new Weapon(
            "magic-longsword",
            "+2 Longsword",
            WeaponType.MELEE,
            Map.of(
                StatType.ATTACK_ROLL, java.util.List.of(new Modifier(2, ModifierType.ENHANCEMENT, new ModifierSource("magic-longsword", "+2 Longsword", SourceType.ITEM))),
                StatType.DAMAGE_ROLL, java.util.List.of(new Modifier(2, ModifierType.ENHANCEMENT, new ModifierSource("magic-longsword", "+2 Longsword", SourceType.ITEM)))
            ),
            DiceRoll.parse("1d8"),
            19,
            2
        );
        Weapon plainDagger = new Weapon(
            "plain-dagger",
            "Dagger",
            WeaponType.MELEE,
            Map.of(),
            DiceRoll.parse("1d4"),
            19,
            2
        );

        attacker.equipWeapon(magicLongsword);
        attacker.equipWeapon(plainDagger);

        // Equipping a magic weapon does not mutate the character's Base Attack Bonus
        assertEquals(1, attacker.getBaseAttackBonus());

        var mockRng = mock(RandomGenerator.class);
        when(mockRng.nextInt(1, 5)).thenReturn(3); // 1d4 rolls 3
        when(mockRng.nextInt(1, 9)).thenReturn(4); // 1d8 rolls 4

        // Attacking with plain dagger: d20 (12) + BAB (1) + STR (2) + weapon (0) = 15 vs AC 15 -> Hit for 3 + 2 = 5 damage
        var daggerResult = ruleEngine.resolveAttack(attacker, plainDagger, target, 12, mockRng);
        assertTrue(daggerResult.isHit());
        assertEquals(15, daggerResult.attackRoll());
        assertEquals(5, daggerResult.damageDealt());

        // Attacking with +2 longsword: d20 (10) + BAB (1) + STR (2) + weapon (2) = 15 vs AC 15 -> Hit for 4 + 2 (STR) + 2 (weapon) = 8 damage
        var swordResult = ruleEngine.resolveAttack(attacker, magicLongsword, target, 10, mockRng);
        assertTrue(swordResult.isHit());
        assertEquals(15, swordResult.attackRoll());
        assertEquals(8, swordResult.damageDealt());
    }

    @Test
    void testCalculateArmorClassHeavyArmorCapsDexToZeroWithTemporaryDexModifiers() {
        // High base Dexterity (20 -> +5)
        Character agileTarget = new Character("agile", "Agile Fighter", 5, 14, 20, 14, 10, 10, 10, 40, 5, 4, 4, 1);
        assertEquals(15, ruleEngine.calculateArmorClass(agileTarget));

        // Equip Heavy Armor (Half-Plate / Stone Plate: +8 Armor, Max Dex 0)
        Armor heavyArmor = new Armor(
            "heavy-plate",
            "Stone Plate",
            Map.of(StatType.ARMOR_CLASS, java.util.List.of(
                new Modifier(8, ModifierType.ARMOR, new ModifierSource("heavy-plate", "Stone Plate", SourceType.ITEM))
            )),
            0
        );
        agileTarget.equipArmor(heavyArmor);
        assertEquals(18, ruleEngine.calculateArmorClass(agileTarget)); // 10 + 0 (capped) + 8 = 18

        // Apply temporary Dexterity spell buff (+4 Enhancement to DEXTERITY -> Dex 24 -> +7)
        Condition catsGrace = new Condition(
            "cats-grace",
            "Cat's Grace",
            Map.of(StatType.DEXTERITY, java.util.List.of(
                new Modifier(4, ModifierType.ENHANCEMENT, new ModifierSource("cats-grace", "Cat's Grace", SourceType.SPELL))
            )),
            5,
            null
        );
        agileTarget.applyCondition(catsGrace);
        assertEquals(18, ruleEngine.calculateArmorClass(agileTarget)); // Still capped at 0!

        // Apply temporary DEXTERITY-typed modifier directly on ARMOR_CLASS (+3)
        EquippableItem dexCharm = new EquippableItem(
            "dex-charm",
            "Dexterity AC Charm",
            Map.of(StatType.ARMOR_CLASS, java.util.List.of(
                new Modifier(3, ModifierType.DEXTERITY, new ModifierSource("dex-charm", "Dexterity AC Charm", SourceType.ITEM))
            ))
        );
        agileTarget.equip(dexCharm);
        assertEquals(18, ruleEngine.calculateArmorClass(agileTarget)); // Direct DEXTERITY AC modifier must not bypass maxDex 0!

        // Verify resolveAttack respects the capped AC 18:
        // Attacker BAB +1, STR +2 = +3. Roll 15 -> total 18 vs AC 18 -> Hit!
        var mockRng = mock(RandomGenerator.class);
        when(mockRng.nextInt(1, 9)).thenReturn(4);
        var hitResult = ruleEngine.resolveAttack(attacker, longsword, agileTarget, 15, mockRng);
        assertTrue(hitResult.isHit());
        assertEquals(18, hitResult.attackRoll());
    }

    @Test
    void testCalculateArmorClassMediumArmorCapsTemporaryDexToTwoAndPreservesPenalties() {
        // Base Dex 12 (+1)
        Character ranger = new Character("ranger", "Ranger", 3, 14, 12, 12, 10, 12, 10, 24, 3, 3, 3, 1);

        // Equip Medium Armor (Breastplate: +6 Armor, Max Dex 2)
        Armor breastplate = new Armor(
            "breastplate",
            "Breastplate",
            Map.of(StatType.ARMOR_CLASS, java.util.List.of(
                new Modifier(6, ModifierType.ARMOR, new ModifierSource("breastplate", "Breastplate", SourceType.ITEM))
            )),
            2
        );
        ranger.equipArmor(breastplate);
        assertEquals(17, ruleEngine.calculateArmorClass(ranger)); // 10 + 1 + 6 = 17

        // Apply temporary +6 Enhancement to DEXTERITY -> Dex 18 (+4), capped to +2 by Medium Armor
        Condition dexBoost = new Condition(
            "dex-boost",
            "Greater Cat's Grace",
            Map.of(StatType.DEXTERITY, java.util.List.of(
                new Modifier(6, ModifierType.ENHANCEMENT, new ModifierSource("dex-boost", "Greater Cat's Grace", SourceType.SPELL))
            ))
        );
        ranger.applyCondition(dexBoost);
        assertEquals(18, ruleEngine.calculateArmorClass(ranger)); // 10 + 2 (capped) + 6 = 18

        // Remove boost and apply heavy Dex penalty (-6 -> Dex 6 -> -2): negative Dex still reduces AC
        ranger.removeCondition(dexBoost);
        Condition clumsy = new Condition(
            "clumsy",
            "Clumsy",
            Map.of(StatType.DEXTERITY, java.util.List.of(
                new Modifier(-6, ModifierType.UNTYPED, new ModifierSource("clumsy", "Clumsy", SourceType.CONDITION))
            ))
        );
        ranger.applyCondition(clumsy);
        assertEquals(14, ruleEngine.calculateArmorClass(ranger)); // 10 - 2 + 6 = 14
    }

    @Test
    void testCalculateArmorClassRejectsNullCharacter() {
        assertThrows(IllegalArgumentException.class, () -> ruleEngine.calculateArmorClass(null));
    }

    @Test
    void testEvaluateAttackDoesNotMutateTargetWhileResolveAttackAppliesDamage() {
        Character attacker = new Character("att", "Attacker", 1, 14, 10, 10, 10, 10, 10, 10, 1, 0, 0, 0);
        Character target = new Character("tgt", "Target", 1, 10, 10, 10, 10, 10, 10, 10, 0, 0, 0, 0);
        Weapon longsword = new Weapon("lswd", "Longsword", WeaponType.MELEE, Map.of(), DiceRoll.parse("1d8"), 19, 2);
        var mockRng = mock(RandomGenerator.class);
        when(mockRng.nextInt(1, 9)).thenReturn(6);

        AttackResult evaluated = ruleEngine.evaluateAttack(attacker, longsword, target, 15, mockRng);
        assertTrue(evaluated.isHit());
        assertEquals(8, evaluated.damageDealt()); // 6 + 2 STR
        assertEquals(0, target.getCurrentDamage());
        assertEquals(10, target.getCurrentHitPoints());

        AttackResult resolved = ruleEngine.resolveAttack(attacker, longsword, target, 15, mockRng);
        assertTrue(resolved.isHit());
        assertEquals(8, resolved.damageDealt());
        assertEquals(8, target.getCurrentDamage());
        assertEquals(2, target.getCurrentHitPoints());
    }

    @Test
    void testWeaponRejectsExcessiveCriticalMultiplierAndEvaluateAttackAvoidsOverflow() {
        assertThrows(IllegalArgumentException.class, () -> new Weapon(
            "bad-crit", "Overcritted", WeaponType.MELEE, Map.of(),
            DiceRoll.parse("1d8"), 20, Weapon.MAX_CRITICAL_MULTIPLIER + 1
        ));

        Weapon maxCritWeapon = new Weapon(
            "max-crit", "Scythe x10", WeaponType.MELEE, Map.of(),
            new DiceRoll(DiceRoll.MAX_DICE, DiceRoll.MAX_SIDES, DiceRoll.MAX_ABS_MODIFIER),
            20, Weapon.MAX_CRITICAL_MULTIPLIER
        );
        Character highBonusAttacker = new Character(
            "high-att", "Titan", 20,
            1_000_000_000, 10, 10, 10, 10, 10,
            100, 20, 10, 0, 0
        );

        var mockRng = mock(RandomGenerator.class);
        when(mockRng.nextInt(1, 21)).thenReturn(20);
        when(mockRng.nextInt(1, DiceRoll.MAX_SIDES + 1)).thenReturn(DiceRoll.MAX_SIDES);

        AttackResult result = ruleEngine.evaluateAttack(highBonusAttacker, maxCritWeapon, target, 20, mockRng);
        assertTrue(result.isHit());
        assertTrue(result.isCritical());
        assertEquals(Integer.MAX_VALUE, result.damageDealt());
    }
}
