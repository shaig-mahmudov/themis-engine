package com.themis.engine.domain;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The primary Aggregate Root representing a Pathfinder 1e character.
 * Coordinates focused internal domain components ({@link StatBlock}, {@link HealthState},
 * {@link EquipmentLoadout}, {@link EffectCollection}, {@link TurnState}, and
 * {@link SpellcastingCollection}) while preserving aggregate invariants.
 */
public class Character implements java.io.Serializable {
    private static final long serialVersionUID = 1L;

    private final String id;
    private final String name;
    private Long version;

    private final StatBlock statBlock;
    private final HealthState healthState = new HealthState();
    private final EquipmentLoadout equipmentLoadout = new EquipmentLoadout();
    private final EffectCollection effectCollection = new EffectCollection();
    private final TurnState turnState = new TurnState();
    private final SpellcastingCollection spellcastingCollection = new SpellcastingCollection();

    public Character(
        String id,
        String name,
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
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Character ID cannot be null or blank");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Character Name cannot be null or blank");
        }

        this.id = id;
        this.name = name;
        this.version = null;
        this.statBlock = new StatBlock(
            level,
            baseStr,
            baseDex,
            baseCon,
            baseInt,
            baseWis,
            baseCha,
            baseHitPoints,
            baseAttackBonus,
            baseFortitude,
            baseReflex,
            baseWill
        );
    }

    // --- Identity & Concurrency Metadata ---

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public int getLevel() {
        return statBlock.getLevel();
    }

    /**
     * Persistence concurrency token. New aggregates have a null version until
     * their first successful save; repository adapters restore it afterwards.
     */
    public Long getVersion() {
        return version;
    }

    public void restoreVersion(Long version) {
        if (version != null && version < 0) {
            throw new IllegalArgumentException("Character version cannot be negative");
        }
        this.version = version;
    }

    // --- Statistics & Explainability ---

    public int getAttributeScore(StatType type) {
        return statBlock.getAttributeScore(type);
    }

    public int getAttributeModifier(StatType type) {
        return statBlock.getAttributeModifier(type);
    }

    /**
     * Calculates Max HP based on base HP + (Constitution Modifier * Level) + HP Modifiers.
     */
    public int getMaxHitPoints() {
        return statBlock.getMaxHitPoints();
    }

    public int getCurrentHitPoints() {
        return healthState.getCurrentHitPoints(getMaxHitPoints());
    }

    public int getBaseAttackBonus() {
        return statBlock.getBaseAttackBonus();
    }

    public int getAttackRollModifier() {
        return statBlock.getAttackRollModifier();
    }

    public int getDamageRollModifier() {
        return statBlock.getDamageRollModifier();
    }

    /**
     * Resolves the total attack roll modifier when attacking with the given weapon,
     * combining character-wide ATTACK_ROLL modifiers with the weapon's own attack modifiers.
     */
    public int getAttackBonusWith(Weapon weapon) {
        return statBlock.getAttackBonusWith(weapon);
    }

    /**
     * Resolves the total flat damage modifier when attacking with the given weapon,
     * combining character-wide DAMAGE_ROLL modifiers with the weapon's own damage modifiers.
     */
    public int getDamageBonusWith(Weapon weapon) {
        return statBlock.getDamageBonusWith(weapon);
    }

    public int getBaseAttackBonusRaw() {
        return statBlock.getBaseAttackBonusRaw();
    }

    public int getBaseHitPoints() {
        return statBlock.getBaseHitPoints();
    }

    public int getBaseAttribute(StatType type) {
        return statBlock.getBaseAttribute(type);
    }

    public int getBaseSave(StatType type) {
        return statBlock.getBaseSave(type);
    }

    public int getCurrentDamage() {
        return healthState.getCurrentDamage();
    }

    public int getArmorClass() {
        return statBlock.getArmorClass(equipmentLoadout.getLowestMaxDexterityBonus());
    }

    public int getSave(StatType saveType) {
        return statBlock.getSave(saveType);
    }

    /**
     * Produces a detailed calculation breakdown for a single {@link StatType}.
     */
    public StatBreakdown explainStat(StatType statType) {
        return explainStat(statType, null);
    }

    /**
     * Produces a detailed calculation breakdown for {@code statType}, optionally scoped
     * to a specific equipped {@code weaponId} when explaining {@code ATTACK_ROLL} or {@code DAMAGE_ROLL}.
     */
    public StatBreakdown explainStat(StatType statType, String weaponId) {
        Weapon weapon = null;
        if (weaponId != null && !weaponId.isBlank()) {
            weapon = equipmentLoadout.findWeaponById(weaponId)
                .orElseThrow(() -> new IllegalArgumentException(
                    "Weapon " + weaponId + " is not equipped on character " + id
                ));
        }
        Integer maxDexCap = equipmentLoadout.getLowestMaxDexterityBonus();
        return statBlock.explainStat(statType, maxDexCap, weapon);
    }

    /**
     * Produces detailed calculation breakdowns across every {@link StatType}.
     */
    public Map<StatType, StatBreakdown> explainAllStats() {
        Integer maxDexCap = equipmentLoadout.getLowestMaxDexterityBonus();
        Map<StatType, StatBreakdown> result = new EnumMap<>(StatType.class);
        for (StatType statType : StatType.values()) {
            result.put(statType, statBlock.explainStat(statType, maxDexCap, null));
        }
        return Map.copyOf(result);
    }

    // --- Component Views ---

    public List<EquippableItem> getEquippedItems() {
        return equipmentLoadout.getEquippedItems();
    }

    public List<Weapon> getEquippedWeapons() {
        return equipmentLoadout.getEquippedWeapons();
    }

    public List<Armor> getEquippedArmors() {
        return equipmentLoadout.getEquippedArmors();
    }

    public List<Condition> getActiveConditions() {
        return effectCollection.getActiveConditions();
    }

    public TurnState getTurnState() {
        return turnState;
    }

    // --- Spellcasting (Single Primary + Multi-Progression Support) ---

    public SpellcastingFeature getSpellcastingFeature() {
        return spellcastingCollection.getPrimaryFeature();
    }

    public void setSpellcastingFeature(SpellcastingFeature spellcastingFeature) {
        spellcastingCollection.setPrimaryFeature(spellcastingFeature);
    }

    public void putSpellcastingProgression(String progressionId, SpellcastingFeature feature) {
        spellcastingCollection.putProgression(progressionId, feature);
    }

    public boolean removeSpellcastingProgression(String progressionId) {
        return spellcastingCollection.removeProgression(progressionId);
    }

    public SpellcastingFeature getSpellcastingProgression(String progressionId) {
        return spellcastingCollection.getProgression(progressionId);
    }

    public Map<String, SpellcastingFeature> getSpellcastingProgressions() {
        return spellcastingCollection.getProgressions();
    }

    /**
     * Dynamically calculates the spell save DC for a spell level based on the character's primary spellcasting progression.
     */
    public int getSpellSaveDC(int spellLevel) {
        SpellcastingFeature primary = spellcastingCollection.getPrimaryFeature();
        if (primary == null) {
            throw new IllegalStateException("Character has no spellcasting feature configured");
        }
        int modifier = getAttributeModifier(primary.getCastingAttribute());
        return primary.calculateSaveDC(spellLevel, modifier);
    }

    public int getSpellSaveDC(String progressionId, int spellLevel) {
        return spellcastingCollection.calculateSaveDC(progressionId, spellLevel, statBlock);
    }

    // --- Damage / Healing logic ---

    public void damage(int amount) {
        healthState.damage(amount, getMaxHitPoints(), getAttributeScore(StatType.CONSTITUTION));
    }

    public void heal(int amount) {
        healthState.heal(amount);
    }

    /**
     * Restores persisted cumulative damage directly without re-clamping against
     * current Constitution or max-HP modifiers.
     */
    public void restoreCurrentDamage(int currentDamage) {
        healthState.restoreCurrentDamage(currentDamage);
    }

    /**
     * Rests the character, resetting turn actions, recovering all spell slots,
     * and clearing all accumulated damage (including from negative hit points).
     * Dead characters cannot rest back to life.
     */
    public void rest() {
        if (isDead()) {
            throw new IllegalStateException("Cannot rest while dead");
        }
        turnState.reset();
        spellcastingCollection.restAndRecoverAll();
        healthState.resetDamage();
    }

    public boolean isConscious() {
        return healthState.isConscious(getMaxHitPoints());
    }

    /**
     * In Pathfinder 1e, you die when your negative HP is equal to or greater than your Constitution SCORE.
     */
    public boolean isDead() {
        return healthState.isDead(getMaxHitPoints(), getAttributeScore(StatType.CONSTITUTION));
    }

    // --- Action & Spellcasting execution ---

    public void consumeAction(ActionType actionType) {
        if (actionType == null) {
            throw new IllegalArgumentException("ActionType cannot be null");
        }
        if (!isConscious() || isDead()) {
            throw new IllegalStateException("Cannot perform actions while unconscious or dead");
        }
        turnState.consume(actionType);
    }

    public void consumeSpellSlot(int spellLevel) {
        if (!isConscious() || isDead()) {
            throw new IllegalStateException("Cannot cast spells while unconscious or dead");
        }
        SpellcastingFeature primary = spellcastingCollection.getPrimaryFeature();
        if (primary == null) {
            throw new IllegalStateException("Character has no spellcasting feature");
        }
        primary.consumeSlot(spellLevel);
    }

    public void consumeSpellSlot(String progressionId, int spellLevel) {
        if (!isConscious() || isDead()) {
            throw new IllegalStateException("Cannot cast spells while unconscious or dead");
        }
        spellcastingCollection.consumeSlot(progressionId, spellLevel);
    }

    // --- Equipment & Conditions logic ---

    public void equip(EquippableItem item) {
        equipmentLoadout.equip(item, statBlock);
    }

    public boolean unequip(EquippableItem item) {
        if (item == null) {
            throw new IllegalArgumentException("Cannot unequip null item");
        }
        return equipmentLoadout.unequipItemById(item.id(), statBlock);
    }

    public boolean unequipItemById(String itemId) {
        return equipmentLoadout.unequipItemById(itemId, statBlock);
    }

    public void equipWeapon(Weapon weapon) {
        equipmentLoadout.equipWeapon(weapon, statBlock);
    }

    public boolean unequipWeapon(Weapon weapon) {
        if (weapon == null) {
            throw new IllegalArgumentException("Cannot unequip null weapon");
        }
        return equipmentLoadout.unequipWeaponById(weapon.id(), statBlock);
    }

    public boolean unequipWeaponById(String weaponId) {
        return equipmentLoadout.unequipWeaponById(weaponId, statBlock);
    }

    public void equipArmor(Armor armor) {
        equipmentLoadout.equipArmor(armor, statBlock);
    }

    public boolean unequipArmor(Armor armor) {
        if (armor == null) {
            throw new IllegalArgumentException("Cannot unequip null armor");
        }
        return equipmentLoadout.unequipArmorById(armor.id(), statBlock);
    }

    public boolean unequipArmorById(String armorId) {
        return equipmentLoadout.unequipArmorById(armorId, statBlock);
    }

    public void applyCondition(Condition condition) {
        effectCollection.applyCondition(condition, statBlock);
    }

    public boolean removeConditionById(String conditionId) {
        return effectCollection.removeConditionById(conditionId, statBlock);
    }

    public boolean removeCondition(Condition condition) {
        return effectCollection.removeCondition(condition, statBlock);
    }

    /**
     * Starts a new turn for the character. Resets the turn's action economy and
     * decrements the duration of active conditions by 1 round.
     */
    public void startTurn() {
        startTurnAndCollectExpired();
    }

    /**
     * Starts a new turn for the character and returns all timed conditions that expired
     * on this tick so callers can publish lifecycle audit events.
     */
    public List<Condition> startTurnAndCollectExpired() {
        turnState.reset();
        return effectCollection.tickRoundOnTurnStart(statBlock);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Character character = (Character) o;
        return id.equals(character.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }
}
