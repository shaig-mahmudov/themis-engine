package com.themis.engine.domain;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Encapsulates a character's base attributes, saving throws, combat bonus stacks,
 * Armor Class calculation (including Dexterity caps), and explainable stat breakdowns.
 */
public final class StatBlock implements java.io.Serializable {
    private static final long serialVersionUID = 1L;

    private static final ModifierSource BASE_DEXTERITY_AC_SOURCE =
        new ModifierSource("attribute-dexterity", "Dexterity", SourceType.GENERIC);

    private final int level;
    private final Map<StatType, Attribute> attributes = new EnumMap<>(StatType.class);
    private final Map<StatType, DerivedStat> saves = new EnumMap<>(StatType.class);
    private final DerivedStat armorClass = new DerivedStat(10);
    private final int baseHitPoints;
    private final int baseAttackBonus;

    private final ModifierStack hitPointsModifierStack = new ModifierStack();
    private final ModifierStack baseAttackBonusModifierStack = new ModifierStack();
    private final ModifierStack attackRollModifierStack = new ModifierStack();
    private final ModifierStack damageRollModifierStack = new ModifierStack();

    public StatBlock(
        int level,
        int baseStr,
        int baseDex,
        int baseCon,
        int baseInt,
        int baseWis,
        int baseCha,
        int baseHitPoints,
        int baseAttackBonus,
        int baseFortitude,
        int baseReflex,
        int baseWill
    ) {
        if (level < 1) {
            throw new IllegalArgumentException("Character Level must be at least 1");
        }
        if (baseStr < 1 || baseDex < 1 || baseCon < 1 || baseInt < 1 || baseWis < 1 || baseCha < 1) {
            throw new IllegalArgumentException("Base ability scores must be at least 1");
        }
        if (baseHitPoints < 1) {
            throw new IllegalArgumentException("Base hit points must be at least 1");
        }
        if (baseAttackBonus < 0) {
            throw new IllegalArgumentException("Base attack bonus cannot be negative");
        }
        if (baseFortitude < 0 || baseReflex < 0 || baseWill < 0) {
            throw new IllegalArgumentException("Base saving throws cannot be negative");
        }

        this.level = level;
        this.baseHitPoints = baseHitPoints;
        this.baseAttackBonus = baseAttackBonus;

        this.attributes.put(StatType.STRENGTH, new Attribute(baseStr));
        this.attributes.put(StatType.DEXTERITY, new Attribute(baseDex));
        this.attributes.put(StatType.CONSTITUTION, new Attribute(baseCon));
        this.attributes.put(StatType.INTELLIGENCE, new Attribute(baseInt));
        this.attributes.put(StatType.WISDOM, new Attribute(baseWis));
        this.attributes.put(StatType.CHARISMA, new Attribute(baseCha));

        this.saves.put(StatType.FORTITUDE, new DerivedStat(baseFortitude));
        this.saves.put(StatType.REFLEX, new DerivedStat(baseReflex));
        this.saves.put(StatType.WILL, new DerivedStat(baseWill));
    }

    public int getLevel() {
        return level;
    }

    public int getAttributeScore(StatType type) {
        return requireAttribute(type).getScore();
    }

    public int getAttributeModifier(StatType type) {
        return requireAttribute(type).getModifier();
    }

    public int getBaseAttribute(StatType type) {
        return requireAttribute(type).getBaseScore();
    }

    public int getBaseSave(StatType type) {
        return requireSave(type).getBaseValue();
    }

    public int getSave(StatType saveType) {
        DerivedStat save = requireSave(saveType);
        return save.getValue(getAttributeModifier(governingAttributeForSave(saveType)));
    }

    public int getBaseHitPoints() {
        return baseHitPoints;
    }

    public int getMaxHitPoints() {
        int conModifier = getAttributeModifier(StatType.CONSTITUTION);
        int rawHp = baseHitPoints + (conModifier * level) + hitPointsModifierStack.getTotal();
        // In Pathfinder, you always gain at least 1 HP per level, even with negative Constitution
        return Math.max(level, rawHp);
    }

    public int getBaseAttackBonusRaw() {
        return baseAttackBonus;
    }

    public int getBaseAttackBonus() {
        return baseAttackBonus + baseAttackBonusModifierStack.getTotal();
    }

    public int getAttackRollModifier() {
        return attackRollModifierStack.getTotal();
    }

    public int getDamageRollModifier() {
        return damageRollModifierStack.getTotal();
    }

    public int getAttackBonusWith(Weapon weapon) {
        if (weapon == null) {
            throw new IllegalArgumentException("Weapon cannot be null");
        }
        ModifierStack combined = new ModifierStack();
        attackRollModifierStack.getModifiers().forEach(combined::add);
        weapon.getModifiersFor(StatType.ATTACK_ROLL).forEach(combined::add);
        weapon.getModifiersFor(StatType.BASE_ATTACK_BONUS).forEach(combined::add);
        return combined.getTotal();
    }

    public int getDamageBonusWith(Weapon weapon) {
        if (weapon == null) {
            throw new IllegalArgumentException("Weapon cannot be null");
        }
        ModifierStack combined = new ModifierStack();
        damageRollModifierStack.getModifiers().forEach(combined::add);
        weapon.getModifiersFor(StatType.DAMAGE_ROLL).forEach(combined::add);
        return combined.getTotal();
    }

    public int getArmorClass(Integer armorMaxDexBonusCap) {
        int dexModifier = getAttributeModifier(StatType.DEXTERITY);

        ModifierStack dexAcStack = new ModifierStack();
        dexAcStack.add(new Modifier(dexModifier, ModifierType.DEXTERITY, BASE_DEXTERITY_AC_SOURCE));
        ModifierStack otherAcStack = new ModifierStack();

        for (Modifier mod : armorClass.getModifierStack().getModifiers()) {
            if (mod.type() == ModifierType.DEXTERITY) {
                dexAcStack.add(mod);
            } else {
                otherAcStack.add(mod);
            }
        }

        int effectiveDexModifier = dexAcStack.getTotal();
        if (armorMaxDexBonusCap != null && effectiveDexModifier > armorMaxDexBonusCap) {
            effectiveDexModifier = armorMaxDexBonusCap;
        }

        return armorClass.getBaseValue() + effectiveDexModifier + otherAcStack.getTotal();
    }

    public void applyModifiers(Map<StatType, List<Modifier>> modifiersMap) {
        for (Map.Entry<StatType, List<Modifier>> entry : modifiersMap.entrySet()) {
            ModifierStack stack = getModifierStackFor(entry.getKey());
            if (stack != null) {
                entry.getValue().forEach(stack::add);
            }
        }
    }

    public void removeModifiers(Map<StatType, List<Modifier>> modifiersMap) {
        for (Map.Entry<StatType, List<Modifier>> entry : modifiersMap.entrySet()) {
            ModifierStack stack = getModifierStackFor(entry.getKey());
            if (stack != null) {
                entry.getValue().forEach(stack::remove);
            }
        }
    }

    public void applyPassiveWeaponModifiers(Map<StatType, List<Modifier>> modifiersMap) {
        for (Map.Entry<StatType, List<Modifier>> entry : modifiersMap.entrySet()) {
            if (!isWeaponScopedStat(entry.getKey())) {
                ModifierStack stack = getModifierStackFor(entry.getKey());
                if (stack != null) {
                    entry.getValue().forEach(stack::add);
                }
            }
        }
    }

    public void removePassiveWeaponModifiers(Map<StatType, List<Modifier>> modifiersMap) {
        for (Map.Entry<StatType, List<Modifier>> entry : modifiersMap.entrySet()) {
            if (!isWeaponScopedStat(entry.getKey())) {
                ModifierStack stack = getModifierStackFor(entry.getKey());
                if (stack != null) {
                    entry.getValue().forEach(stack::remove);
                }
            }
        }
    }

    /**
     * Produces a detailed breakdown showing base terms, applied modifiers, suppressed modifiers,
     * and armor Dexterity cap adjustments for any {@link StatType}.
     */
    public StatBreakdown explainStat(StatType statType, Integer armorMaxDexBonusCap, Weapon weapon) {
        if (statType == null) {
            throw new IllegalArgumentException("StatType cannot be null");
        }
        if (weapon != null && statType != StatType.ATTACK_ROLL && statType != StatType.DAMAGE_ROLL) {
            throw new IllegalArgumentException("Weapon context is only supported for ATTACK_ROLL and DAMAGE_ROLL explanations");
        }

        if (statType.isAbilityScore()) {
            Attribute attr = requireAttribute(statType);
            ModifierStackEvaluation eval = attr.getModifierStack().evaluate();
            int baseScore = attr.getBaseScore();
            int score = baseScore + eval.total();
            int mod = Math.floorDiv(score - 10, 2);
            return new StatBreakdown(
                statType,
                null,
                baseScore,
                List.of(new StatComponent("Base " + statType.name(), baseScore)),
                eval.appliedModifiers(),
                eval.suppressedModifiers(),
                null,
                false,
                score,
                List.of("Derived ability modifier: " + formatSigned(mod))
            );
        }

        return switch (statType) {
            case FORTITUDE, REFLEX, WILL -> explainSave(statType);
            case ARMOR_CLASS -> explainArmorClass(armorMaxDexBonusCap);
            case HIT_POINTS -> explainHitPoints();
            case BASE_ATTACK_BONUS -> explainBaseAttackBonus();
            case ATTACK_ROLL -> explainAttackRoll(weapon);
            case DAMAGE_ROLL -> explainDamageRoll(weapon);
            default -> throw new IllegalArgumentException("Unsupported StatType: " + statType);
        };
    }

    private StatBreakdown explainSave(StatType saveType) {
        DerivedStat save = requireSave(saveType);
        StatType govAttr = governingAttributeForSave(saveType);
        int attrMod = getAttributeModifier(govAttr);
        ModifierStackEvaluation eval = save.getModifierStack().evaluate();
        int baseValue = save.getBaseValue();
        int finalValue = baseValue + attrMod + eval.total();
        return new StatBreakdown(
            saveType,
            null,
            baseValue,
            List.of(
                new StatComponent("Base " + saveType.name(), baseValue),
                new StatComponent(govAttr.name() + " Modifier", attrMod)
            ),
            eval.appliedModifiers(),
            eval.suppressedModifiers(),
            null,
            false,
            finalValue,
            List.of()
        );
    }

    private StatBreakdown explainArmorClass(Integer armorMaxDexBonusCap) {
        int dexModifier = getAttributeModifier(StatType.DEXTERITY);
        ModifierStack dexAcStack = new ModifierStack();
        dexAcStack.add(new Modifier(dexModifier, ModifierType.DEXTERITY, BASE_DEXTERITY_AC_SOURCE));
        ModifierStack otherAcStack = new ModifierStack();

        for (Modifier mod : armorClass.getModifierStack().getModifiers()) {
            if (mod.type() == ModifierType.DEXTERITY) {
                dexAcStack.add(mod);
            } else {
                otherAcStack.add(mod);
            }
        }

        ModifierStackEvaluation dexEval = dexAcStack.evaluate();
        ModifierStackEvaluation otherEval = otherAcStack.evaluate();

        int uncappedDex = dexEval.total();
        boolean capApplied = armorMaxDexBonusCap != null && uncappedDex > armorMaxDexBonusCap;
        int effectiveDex = capApplied ? armorMaxDexBonusCap : uncappedDex;

        List<StatComponent> components = new ArrayList<>();
        components.add(new StatComponent("Base Armor Class", armorClass.getBaseValue()));
        List<String> notes = new ArrayList<>();
        if (capApplied) {
            int adjustment = armorMaxDexBonusCap - uncappedDex;
            components.add(new StatComponent("Armor Max Dexterity Cap Adjustment", adjustment));
            notes.add(
                "Equipped armor maxDexterityBonus capped Dexterity AC contribution from "
                    + uncappedDex + " to " + armorMaxDexBonusCap
            );
        }

        List<Modifier> applied = new ArrayList<>(dexEval.appliedModifiers().size() + otherEval.appliedModifiers().size());
        applied.addAll(dexEval.appliedModifiers());
        applied.addAll(otherEval.appliedModifiers());

        List<SuppressedModifier> suppressed = new ArrayList<>(
            dexEval.suppressedModifiers().size() + otherEval.suppressedModifiers().size()
        );
        suppressed.addAll(dexEval.suppressedModifiers());
        suppressed.addAll(otherEval.suppressedModifiers());

        int finalAc = armorClass.getBaseValue() + effectiveDex + otherEval.total();
        return new StatBreakdown(
            StatType.ARMOR_CLASS,
            null,
            armorClass.getBaseValue(),
            components,
            applied,
            suppressed,
            armorMaxDexBonusCap,
            capApplied,
            finalAc,
            notes
        );
    }

    private StatBreakdown explainHitPoints() {
        int conModifier = getAttributeModifier(StatType.CONSTITUTION);
        ModifierStackEvaluation eval = hitPointsModifierStack.evaluate();
        int conContribution = conModifier * level;
        int rawHp = baseHitPoints + conContribution + eval.total();

        List<StatComponent> components = new ArrayList<>();
        components.add(new StatComponent("Base Hit Points", baseHitPoints));
        components.add(new StatComponent("CONSTITUTION Modifier x Level", conContribution));
        List<String> notes = new ArrayList<>();
        int finalHp = Math.max(level, rawHp);
        if (rawHp < level) {
            components.add(new StatComponent("Minimum 1 HP/Level Floor Adjustment", level - rawHp));
            notes.add("Applied Pathfinder minimum 1 HP per level floor (" + level + ")");
        }

        return new StatBreakdown(
            StatType.HIT_POINTS,
            null,
            baseHitPoints,
            components,
            eval.appliedModifiers(),
            eval.suppressedModifiers(),
            null,
            false,
            finalHp,
            notes
        );
    }

    private StatBreakdown explainBaseAttackBonus() {
        ModifierStackEvaluation eval = baseAttackBonusModifierStack.evaluate();
        int finalBab = baseAttackBonus + eval.total();
        return new StatBreakdown(
            StatType.BASE_ATTACK_BONUS,
            null,
            baseAttackBonus,
            List.of(new StatComponent("Base Attack Bonus", baseAttackBonus)),
            eval.appliedModifiers(),
            eval.suppressedModifiers(),
            null,
            false,
            finalBab,
            List.of()
        );
    }

    private StatBreakdown explainAttackRoll(Weapon weapon) {
        if (weapon == null) {
            ModifierStackEvaluation eval = attackRollModifierStack.evaluate();
            return new StatBreakdown(
                StatType.ATTACK_ROLL,
                null,
                0,
                List.of(),
                eval.appliedModifiers(),
                eval.suppressedModifiers(),
                null,
                false,
                eval.total(),
                List.of("Character-wide ATTACK_ROLL modifiers without a specific weapon")
            );
        }

        StatType attackAttr = switch (weapon.type()) {
            case MELEE -> StatType.STRENGTH;
            case RANGED, FINESSE -> StatType.DEXTERITY;
        };
        int bab = getBaseAttackBonus();
        int attrMod = getAttributeModifier(attackAttr);

        ModifierStack combined = new ModifierStack();
        attackRollModifierStack.getModifiers().forEach(combined::add);
        weapon.getModifiersFor(StatType.ATTACK_ROLL).forEach(combined::add);
        weapon.getModifiersFor(StatType.BASE_ATTACK_BONUS).forEach(combined::add);
        ModifierStackEvaluation eval = combined.evaluate();

        int finalBonus = bab + attrMod + eval.total();
        return new StatBreakdown(
            StatType.ATTACK_ROLL,
            weapon.id(),
            bab,
            List.of(
                new StatComponent("Effective Base Attack Bonus", bab),
                new StatComponent(attackAttr.name() + " Modifier", attrMod)
            ),
            eval.appliedModifiers(),
            eval.suppressedModifiers(),
            null,
            false,
            finalBonus,
            List.of("Weapon: " + weapon.name() + " (" + weapon.type() + ")")
        );
    }

    private StatBreakdown explainDamageRoll(Weapon weapon) {
        if (weapon == null) {
            ModifierStackEvaluation eval = damageRollModifierStack.evaluate();
            return new StatBreakdown(
                StatType.DAMAGE_ROLL,
                null,
                0,
                List.of(),
                eval.appliedModifiers(),
                eval.suppressedModifiers(),
                null,
                false,
                eval.total(),
                List.of("Character-wide DAMAGE_ROLL modifiers without a specific weapon")
            );
        }

        int attrBonus = switch (weapon.type()) {
            case MELEE, FINESSE -> getAttributeModifier(StatType.STRENGTH);
            case RANGED -> 0;
        };
        String attrLabel = weapon.type() == WeaponType.RANGED
            ? "Ranged Strength Contribution"
            : "STRENGTH Modifier";

        ModifierStack combined = new ModifierStack();
        damageRollModifierStack.getModifiers().forEach(combined::add);
        weapon.getModifiersFor(StatType.DAMAGE_ROLL).forEach(combined::add);
        ModifierStackEvaluation eval = combined.evaluate();

        int finalDamageBonus = attrBonus + eval.total();
        return new StatBreakdown(
            StatType.DAMAGE_ROLL,
            weapon.id(),
            attrBonus,
            List.of(new StatComponent(attrLabel, attrBonus)),
            eval.appliedModifiers(),
            eval.suppressedModifiers(),
            null,
            false,
            finalDamageBonus,
            List.of("Weapon: " + weapon.name() + " (" + weapon.damageRoll() + ", x" + weapon.criticalMultiplier() + ")")
        );
    }

    private Attribute requireAttribute(StatType type) {
        Attribute attr = attributes.get(type);
        if (attr == null) {
            throw new IllegalArgumentException("Invalid attribute type: " + type);
        }
        return attr;
    }

    private DerivedStat requireSave(StatType type) {
        DerivedStat save = saves.get(type);
        if (save == null) {
            throw new IllegalArgumentException("Invalid saving throw type: " + type);
        }
        return save;
    }

    private static StatType governingAttributeForSave(StatType saveType) {
        return switch (saveType) {
            case FORTITUDE -> StatType.CONSTITUTION;
            case REFLEX -> StatType.DEXTERITY;
            case WILL -> StatType.WISDOM;
            default -> throw new IllegalArgumentException("StatType is not a saving throw: " + saveType);
        };
    }

    private static boolean isWeaponScopedStat(StatType statType) {
        return statType == StatType.ATTACK_ROLL
            || statType == StatType.DAMAGE_ROLL
            || statType == StatType.BASE_ATTACK_BONUS;
    }

    private ModifierStack getModifierStackFor(StatType statType) {
        if (attributes.containsKey(statType)) {
            return attributes.get(statType).getModifierStack();
        } else if (saves.containsKey(statType)) {
            return saves.get(statType).getModifierStack();
        } else if (statType == StatType.ARMOR_CLASS) {
            return armorClass.getModifierStack();
        } else if (statType == StatType.HIT_POINTS) {
            return hitPointsModifierStack;
        } else if (statType == StatType.BASE_ATTACK_BONUS) {
            return baseAttackBonusModifierStack;
        } else if (statType == StatType.ATTACK_ROLL) {
            return attackRollModifierStack;
        } else if (statType == StatType.DAMAGE_ROLL) {
            return damageRollModifierStack;
        }
        return null;
    }

    private static String formatSigned(int value) {
        return value >= 0 ? "+" + value : Integer.toString(value);
    }
}
