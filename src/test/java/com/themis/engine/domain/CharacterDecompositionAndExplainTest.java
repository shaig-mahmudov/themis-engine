package com.themis.engine.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CharacterDecompositionAndExplainTest {

    private static Modifier mod(int value, ModifierType type, String sourceId, String sourceName, SourceType sourceType) {
        return new Modifier(value, type, new ModifierSource(sourceId, sourceName, sourceType));
    }

    @Test
    void modifierStackEvaluateExplainsSameSourceCrossSourceTiesAndZeroModifiers() {
        ModifierStack stack = new ModifierStack();
        Modifier zeroUntyped = mod(0, ModifierType.UNTYPED, "feat-0", "Zero Feat", SourceType.FEAT);
        Modifier beltWeak = mod(2, ModifierType.ENHANCEMENT, "belt-1", "Belt +2", SourceType.ITEM);
        Modifier beltStrong = mod(4, ModifierType.ENHANCEMENT, "belt-1", "Belt +4", SourceType.ITEM);
        Modifier glovesTied = mod(4, ModifierType.ENHANCEMENT, "gloves-2", "Gloves +4", SourceType.ITEM);
        Modifier bullStrength = mod(2, ModifierType.ENHANCEMENT, "spell-bull", "Bull's Strength", SourceType.SPELL);
        Modifier dodgeA = mod(1, ModifierType.DODGE, "feat-dodge", "Dodge", SourceType.FEAT);
        Modifier dodgeB = mod(1, ModifierType.DODGE, "haste-spell", "Haste", SourceType.SPELL);
        Modifier curseA = mod(-3, ModifierType.MORALE, "curse-1", "Crushing Despair", SourceType.SPELL);
        Modifier curseB = mod(-1, ModifierType.MORALE, "curse-2", "Shaken Variant", SourceType.CONDITION);

        stack.add(zeroUntyped);
        stack.add(beltWeak);
        stack.add(beltStrong);
        stack.add(glovesTied);
        stack.add(bullStrength);
        stack.add(dodgeA);
        stack.add(dodgeB);
        stack.add(curseA);
        stack.add(curseB);

        ModifierStackEvaluation eval = stack.evaluate();
        assertEquals(stack.getTotal(), eval.total());
        assertEquals(4 + 1 + 1 - 3, eval.total());

        int appliedSum = eval.appliedModifiers().stream().mapToInt(Modifier::value).sum();
        assertEquals(eval.total(), appliedSum);
        assertEquals(4, eval.appliedModifiers().size());

        assertTrue(eval.suppressedModifiers().stream()
            .anyMatch(s -> s.reason() == SuppressionReason.ZERO_VALUE && s.modifier().equals(zeroUntyped)));
        assertTrue(eval.suppressedModifiers().stream()
            .anyMatch(s -> s.reason() == SuppressionReason.SAME_SOURCE_DOES_NOT_STACK && s.modifier().equals(beltWeak)));
        assertTrue(eval.suppressedModifiers().stream()
            .anyMatch(s -> s.reason() == SuppressionReason.NON_STACKING_TYPE_SUPERSEDED && s.modifier().equals(glovesTied)));
        assertTrue(eval.suppressedModifiers().stream()
            .anyMatch(s -> s.reason() == SuppressionReason.NON_STACKING_TYPE_SUPERSEDED && s.modifier().equals(bullStrength)));
        assertTrue(eval.suppressedModifiers().stream()
            .anyMatch(s -> s.reason() == SuppressionReason.NON_STACKING_TYPE_SUPERSEDED && s.modifier().equals(curseB)));
    }

    @Test
    void explainStatCoversAllStatTypesIncludingArmorCapHpFloorAndWeapons() {
        Character hero = new Character(
            "explain-hero", "Valeros", 2,
            16, 18, 6, 10, 12, 8,
            1, 2, 3, 2, 1
        );

        // Armor AC +4 with maxDexterityBonus = 2 caps DEX 18 (+4 -> +2)
        hero.equipArmor(new Armor(
            "breastplate", "Chain Breastplate",
            Map.of(StatType.ARMOR_CLASS, List.of(mod(4, ModifierType.ARMOR, "breastplate", "Chain Breastplate", SourceType.ITEM))),
            2
        ));
        // Duplicate/superseded armor bonus from item
        hero.equip(new EquippableItem(
            "bracers", "Bracers of Armor +2",
            Map.of(
                StatType.ARMOR_CLASS, List.of(
                    mod(2, ModifierType.ARMOR, "bracers", "Bracers of Armor +2", SourceType.ITEM),
                    mod(1, ModifierType.DODGE, "bracers", "Dodge Charm", SourceType.ITEM)
                ),
                StatType.HIT_POINTS, List.of(mod(0, ModifierType.UNTYPED, "zero-hp", "Cosmetic", SourceType.ITEM))
            )
        ));

        Weapon meleeSword = new Weapon(
            "longsword", "Longsword +1", WeaponType.MELEE,
            Map.of(
                StatType.ATTACK_ROLL, List.of(mod(1, ModifierType.ENHANCEMENT, "longsword", "Longsword +1", SourceType.ITEM)),
                StatType.DAMAGE_ROLL, List.of(mod(1, ModifierType.ENHANCEMENT, "longsword", "Longsword +1", SourceType.ITEM))
            ),
            DiceRoll.parse("1d8"), 19, 2
        );
        Weapon longbow = new Weapon(
            "longbow", "Longbow +1", WeaponType.RANGED,
            Map.of(StatType.ATTACK_ROLL, List.of(mod(1, ModifierType.ENHANCEMENT, "longbow", "Longbow +1", SourceType.ITEM))),
            DiceRoll.parse("1d8"), 20, 3
        );
        hero.equipWeapon(meleeSword);
        hero.equipWeapon(longbow);

        Map<StatType, StatBreakdown> all = hero.explainAllStats();
        assertEquals(StatType.values().length, all.size());
        for (StatBreakdown breakdown : all.values()) {
            int componentsSum = breakdown.components().stream().mapToInt(StatComponent::value).sum();
            int appliedSum = breakdown.appliedModifiers().stream().mapToInt(Modifier::value).sum();
            assertEquals(breakdown.finalValue(), componentsSum + appliedSum, "Mismatch for " + breakdown.statType());
        }

        StatBreakdown ac = all.get(StatType.ARMOR_CLASS);
        assertEquals(10 + 2 + 4 + 1, ac.finalValue());
        assertEquals(hero.getArmorClass(), ac.finalValue());
        assertTrue(ac.armorDexCapApplied());
        assertEquals(2, ac.armorMaxDexBonus());
        assertTrue(ac.suppressedModifiers().stream()
            .anyMatch(s -> s.reason() == SuppressionReason.NON_STACKING_TYPE_SUPERSEDED && s.modifier().value() == 2));

        // Base HP 1 + CON 6 (-2)*2 = -3 -> clamped up to level=2 floor!
        StatBreakdown hp = all.get(StatType.HIT_POINTS);
        assertEquals(2, hp.finalValue());
        assertEquals(hero.getMaxHitPoints(), hp.finalValue());
        assertTrue(hp.components().stream().anyMatch(c -> c.label().contains("Floor") && c.value() == 5));

        StatBreakdown meleeAttack = hero.explainStat(StatType.ATTACK_ROLL, "longsword");
        assertEquals(2 + 3 + 1, meleeAttack.finalValue());
        assertEquals("longsword", meleeAttack.weaponId());
        assertEquals(
            meleeAttack.finalValue(),
            meleeAttack.components().stream().mapToInt(StatComponent::value).sum()
                + meleeAttack.appliedModifiers().stream().mapToInt(Modifier::value).sum()
        );

        StatBreakdown rangedDamage = hero.explainStat(StatType.DAMAGE_ROLL, "longbow");
        assertEquals(0, rangedDamage.finalValue());

        assertThrows(IllegalArgumentException.class, () -> hero.explainStat(StatType.ARMOR_CLASS, "longsword"));
        assertThrows(IllegalArgumentException.class, () -> hero.explainStat(StatType.ATTACK_ROLL, "unequipped-weapon"));
    }

    @Test
    void multiProgressionSpellcastingAndTurnStartExpiredCollectionWorkThroughCharacter() {
        Character mystic = new Character(
            "mystic-1", "Seoni", 5,
            10, 12, 12, 16, 14, 18,
            30, 2, 2, 2, 5
        );

        SpellcastingFeature wizard = new SpellcastingFeature(5, StatType.INTELLIGENCE);
        wizard.setMaxSlots(1, 2);
        wizard.setRemainingSlots(1, 2);

        SpellcastingFeature cleric = new SpellcastingFeature(3, StatType.WISDOM);
        cleric.setMaxSlots(1, 1);
        cleric.setRemainingSlots(1, 1);

        mystic.putSpellcastingProgression("wizard", wizard);
        mystic.putSpellcastingProgression("cleric", cleric);

        assertEquals(10 + 1 + 3, mystic.getSpellSaveDC("wizard", 1));
        assertEquals(10 + 1 + 2, mystic.getSpellSaveDC("cleric", 1));

        mystic.consumeSpellSlot("wizard", 1);
        mystic.consumeSpellSlot("cleric", 1);
        assertEquals(1, mystic.getSpellcastingProgression("wizard").getRemainingSlots(1));
        assertEquals(0, mystic.getSpellcastingProgression("cleric").getRemainingSlots(1));

        mystic.rest();
        assertEquals(2, mystic.getSpellcastingProgression("wizard").getRemainingSlots(1));
        assertEquals(1, mystic.getSpellcastingProgression("cleric").getRemainingSlots(1));

        Condition expiring = new Condition(
            "cond-1", "Guidance",
            Map.of(StatType.ATTACK_ROLL, List.of(mod(1, ModifierType.MORALE, "guidance", "Guidance", SourceType.SPELL))),
            1,
            null
        );
        mystic.applyCondition(expiring);
        assertEquals(1, mystic.getActiveConditions().size());

        List<Condition> expired = mystic.startTurnAndCollectExpired();
        assertEquals(1, expired.size());
        assertEquals("cond-1", expired.get(0).id());
        assertTrue(mystic.getActiveConditions().isEmpty());
        assertEquals(0, mystic.getAttackRollModifier());
    }
}
