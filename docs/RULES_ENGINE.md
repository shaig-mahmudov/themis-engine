# Pathfinder 1e Rules Engine Guide

**Last Updated:** 2026-12-13

This document describes the Pathfinder First Edition domain mechanics implemented in [`com.themis.engine.domain`](../src/main/java/com/themis/engine/domain). All domain classes are pure Java 21 with zero Spring or JPA dependencies. Inside `Character`, state and rules are coordinated across six focused internal components (`StatBlock`, `HealthState`, `EquipmentLoadout`, `EffectCollection`, `TurnState`, and `SpellcastingCollection`).

---

## 1. Core Attributes & Modifiers

Implemented in [`Attribute.java`](../src/main/java/com/themis/engine/domain/Attribute.java) and [`StatType.java`](../src/main/java/com/themis/engine/domain/StatType.java):

- **Six Core Ability Scores:** `STRENGTH`, `DEXTERITY`, `CONSTITUTION`, `INTELLIGENCE`, `WISDOM`, `CHARISMA` (base score must be `>= 0`).
- **Effective Score:** `baseScore + modifierStack.getTotal()`.
- **Attribute Modifier:** `Math.floorDiv(effectiveScore - 10, 2)` (e.g., score `10` → `0`, `11` → `0`, `9` → `-1`, `16` → `+3`).

---

## 2. Modifier Stacking Engine

Implemented in [`ModifierStack.java`](../src/main/java/com/themis/engine/domain/ModifierStack.java), [`Modifier.java`](../src/main/java/com/themis/engine/domain/Modifier.java), [`ModifierType.java`](../src/main/java/com/themis/engine/domain/ModifierType.java), and [`ModifierSource.java`](../src/main/java/com/themis/engine/domain/ModifierSource.java) (see [ADR-001](ADR/ADR-001-modifier-source-representation.md)):

1. **Group by `ModifierType`:** Modifiers are partitioned by their type (`ARMOR`, `SHIELD`, `DEXTERITY`, `SIZE`, `NATURAL_ARMOR`, `DEFLECTION`, `DODGE`, `ENHANCEMENT`, `MORALE`, `LUCK`, `SACRED`, `PROFANE`, `INSIGHT`, `RESISTANCE`, `ALCHEMICAL`, `UNTYPED`).
2. **Group by Source Identity:** Within each `ModifierType`, modifiers are grouped by `(source.id(), source.type())`. Display-name differences do not split a source.
3. **Resolve per Source:** For each `(type, source)` group, only the **highest positive bonus** (`> 0`) and **worst negative penalty** (`< 0`) are kept, preventing the same source from stacking with itself even for `DODGE` or `UNTYPED`.
4. **Resolve Across Sources:**
   - **Stackable types (`DODGE`, `UNTYPED`):** Sum all resolved bonuses and penalties across distinct sources.
   - **Non-stackable types (all other 14 types):** Take only the single highest positive bonus and the single worst negative penalty across sources, then add them together so bonuses and penalties net out.
5. **Explainable Evaluation (`ModifierStack.evaluate()` & `StatBreakdown`):**
   - `ModifierStack.evaluate()` produces [`ModifierStackEvaluation`](../src/main/java/com/themis/engine/domain/ModifierStackEvaluation.java) (`total`, `appliedModifiers`, `suppressedModifiers`), recording whether suppressed entries were dropped due to `ZERO_VALUE`, `SAME_SOURCE_DOES_NOT_STACK`, or `NON_STACKING_TYPE_SUPERSEDED`. `getTotal()` delegates to `evaluate().total()` so numeric totals and audit explanations never diverge.
   - `Character.explainStat(...)` / `Character.explainAllStats()` compute [`StatBreakdown`](../src/main/java/com/themis/engine/domain/StatBreakdown.java) including base components, armor max-Dexterity cap adjustments, 1 HP/level floors, and optional weapon-scoped `ATTACK_ROLL`/`DAMAGE_ROLL` breakdowns.

---

## 3. Armor Class, Saving Throws & Base Attack Bonus

Implemented in [`Character.java`](../src/main/java/com/themis/engine/domain/Character.java) and [`DerivedStat.java`](../src/main/java/com/themis/engine/domain/DerivedStat.java):

### Armor Class (`ADR-002`)
1. Starts from base AC `10`.
2. Combines the character's current `DEXTERITY` modifier (tagged with `ModifierType.DEXTERITY` and source `attribute-dexterity`) with any explicit `ModifierType.DEXTERITY` modifiers targeting `StatType.ARMOR_CLASS` in a `ModifierStack` so non-stacking `DEXTERITY` rules apply uniformly.
3. Finds the lowest non-null `maxDexterityBonus` across all equipped [`Armor`](../src/main/java/com/themis/engine/domain/Armor.java) records. If present and lower than the resolved Dexterity AC modifier, caps the Dexterity contribution to that value (see [ADR-002](ADR/ADR-002-armor-class-max-dexterity-bonus-capping.md)).
4. Adds all non-`DEXTERITY` `ARMOR_CLASS` modifiers (`ARMOR`, `SHIELD`, `DEFLECTION`, `DODGE`, `NATURAL_ARMOR`, etc.).

### Saving Throws & Base Attack Bonus
- **Fortitude:** `baseFortitude + CON_mod + FORTITUDE modifiers`
- **Reflex:** `baseReflex + DEX_mod + REFLEX modifiers`
- **Will:** `baseWill + WIS_mod + WILL modifiers`
- **Base Attack Bonus:** `baseAttackBonus + BASE_ATTACK_BONUS modifiers`

---

## 4. Hit Points, Damage, Healing, Consciousness & Death (`ADR-003`)

Implemented in [`Character.java`](../src/main/java/com/themis/engine/domain/Character.java) (see [ADR-003](ADR/ADR-003-hit-points-tracking-structure.md)):

- **Maximum Hit Points:**
  $$\text{maxHP} = \max\big(\text{level},\ \text{baseHitPoints} + (\text{CON\_mod} \times \text{level}) + \text{HIT\_POINTS modifiers}\big)$$
  Enforces Pathfinder's minimum of `1` HP per level even with negative Constitution modifiers.
- **Current Hit Points:**
  $$\text{currentHP} = \text{maxHP} - \text{currentDamage}$$
  Because `currentDamage` is persisted rather than `currentHitPoints`, Constitution buffs or drains dynamically scale both max and current HP.
- **Damage & Healing:**
  - `damage(amount)` (`amount >= 0`) increments `currentDamage`, clamped to `[0, max(0, maxHP + CON_score)]`.
  - `heal(amount)` (`amount >= 0`) decrements `currentDamage`, clamped at `>= 0`.
- **Consciousness & Death Thresholds:**
  - `isConscious()` is `true` when `currentHP >= 0`.
  - `isDead()` is `true` when `currentHP <= -CON_score`.
- **Resting (`rest()`):** Throws `IllegalStateException` if `isDead()`. Otherwise resets `TurnState`, restores all spell slots (`restAndRecover()`), and clears `currentDamage` to `0`.

---

## 5. Equipment, Weapons & Armor

- **Upsert-by-ID:** Equipping an [`EquippableItem`](../src/main/java/com/themis/engine/domain/EquippableItem.java), [`Weapon`](../src/main/java/com/themis/engine/domain/Weapon.java), or [`Armor`](../src/main/java/com/themis/engine/domain/Armor.java) whose `id` is already equipped first unequips the previous entry with that `id` before applying the new modifiers. Unequipping an absent ID returns `false` and is a safe no-op without dirtying persistence versions.
- **Weapon Bounds:** `DiceRoll` enforces `1`–`100` dice, `1`–`1000` sides, and `|modifier| <= 10000`; `Weapon` enforces `criticalThreatMin` `15`–`20` and `criticalMultiplier` `2`–`10`; damage totals use `long` arithmetic clamped to `[1, Integer.MAX_VALUE]`.
- **Weapon Modifier Scoping:** When a `Weapon` is equipped, modifiers targeting `StatType.ATTACK_ROLL`, `StatType.BASE_ATTACK_BONUS`, or `StatType.DAMAGE_ROLL` are **scoped to that specific weapon** and are evaluated only when computing `getAttackBonusWith(weapon)` / `getDamageBonusWith(weapon)` during an attack with that weapon. Any other stat modifiers on a weapon (e.g., `ARMOR_CLASS` or `SAVES`) apply passively while equipped.

---

## 6. Conditions & Duration Ticks

Implemented in [`Condition.java`](../src/main/java/com/themis/engine/domain/Condition.java) and `Character`:

- **Idempotent Replacement:** Applying a condition with an existing `id` replaces the previous instance and its modifiers.
- **Stacking Group Normalization:** `Condition`'s compact constructor rewrites every modifier's `ModifierSource` to `SourceType.CONDITION` with:
  - `id = "group-" + stackingGroup` and `name = stackingGroup` when `stackingGroup` is non-blank, or
  - `id = condition.id` and `name = condition.name` otherwise.
  Because `ModifierStack` groups by `(source.id, source.type)`, conditions sharing a `stackingGroup` will not stack even if they apply `UNTYPED` or `DODGE` modifiers.
- **Timed Durations (`durationRounds`):** When `Character.startTurn()` runs, every active condition with a non-null `durationRounds` decrements its remaining duration by `1`; conditions reaching `<= 0` are removed along with their modifiers.

---

## 7. Action Economy & Spellcasting

### Turn Action Economy ([`ActionType.java`](../src/main/java/com/themis/engine/domain/ActionType.java), [`TurnState.java`](../src/main/java/com/themis/engine/domain/TurnState.java))
Each turn provides `1` Standard action, `1` Move action, `1` Swift action, and unlimited Free actions:
- `STANDARD`: consumes `standardUsed`.
- `MOVE`: consumes `moveUsed` if available; otherwise downgrades and consumes `standardUsed` (allowing double movement).
- `SWIFT`: consumes `swiftUsed`.
- `FREE`: always available; modifies no flags.
- `FULL_ROUND`: requires both `!standardUsed && !moveUsed` and consumes both.

Attempting an unavailable action throws [`ActionNotAvailableException`](../src/main/java/com/themis/engine/domain/ActionNotAvailableException.java). Calling `consumeAction` or `consumeSpellSlot` while unconscious or dead throws `IllegalStateException`.

### Spellcasting ([`SpellcastingFeature.java`](../src/main/java/com/themis/engine/domain/SpellcastingFeature.java), [`SpellcastingCollection.java`](../src/main/java/com/themis/engine/domain/SpellcastingCollection.java))
- `SpellcastingCollection` supports multiple keyed progressions (e.g., `"wizard"` + `"cleric"`) while preserving backward-compatible access to the primary `"default"` progression.
- Each `SpellcastingFeature` tracks `casterLevel` (`>= 1`), `castingAttribute` (must satisfy `StatType.isAbilityScore()`), and `maxSlots`/`remainingSlots` for spell levels `0` through `9`.
- **Spell Save DC:**
  $$\text{Save DC}(\text{level}) = 10 + \text{level} + \text{getAttributeModifier}(\text{castingAttribute})$$
- `consumeSpellSlot(...)` decrements `remainingSlots[level]` (or throws `IllegalStateException` if `0` remaining); `rest()` restores `remainingSlots` to `maxSlots` across all configured progressions.

---

## 8. Combat Attack Resolution

Implemented in [`RuleEngine.java`](../src/main/java/com/themis/engine/domain/RuleEngine.java), [`DiceRoll.java`](../src/main/java/com/themis/engine/domain/DiceRoll.java), and [`CombatCommandService.java`](../src/main/java/com/themis/engine/application/combat/CombatCommandService.java):

1. **Preconditions (`CombatCommandService`):**
   - Attacker and target must exist (`ResourceNotFoundException` → `404`).
   - Weapon must be equipped on attacker (`IllegalArgumentException` → `400`).
   - Attacker must be conscious and not dead (`IllegalStateException` → `400`).
   - Attacker must have `ActionType.STANDARD` available (`ActionNotAvailableException` → `400`).
2. **Attack Bonus by `WeaponType`:**
   - `MELEE` → `BAB + STR_mod + getAttackBonusWith(weapon)`
   - `RANGED` / `FINESSE` → `BAB + DEX_mod + getAttackBonusWith(weapon)`
   - `totalAttackRoll = d20Roll + attackBonus`
3. **Hit Determination:**
   - `d20Roll == 20`: automatic hit.
   - `d20Roll == 1`: automatic miss.
   - Otherwise: hits if `totalAttackRoll >= targetAC`.
4. **Critical Threat & Confirmation:**
   - If the attack hits and `d20Roll >= weapon.criticalThreatMin()` (`15`–`20`), rolls a confirmation `1d20` (`confirmD20`).
   - Confirms critical if `confirmD20 == 20 || (confirmD20 != 1 && confirmD20 + attackBonus >= targetAC)`.
5. **Damage Calculation & Application:**
   - `multiplier = isCritical ? weapon.criticalMultiplier() : 1`
   - Attribute damage bonus: `STR_mod` for `MELEE` and `FINESSE`; `0` for `RANGED`.
   - Repeats `multiplier` times: `weapon.damageRoll().roll(random) + damageAttrBonus + getDamageBonusWith(weapon)`.
   - `damageDealt = Math.max(1, damageSum)` (minimum 1 damage on any hit).
   - Calls `target.damage(damageDealt)` and consumes attacker's `STANDARD` action.

---

## 9. Encounter & Initiative Lifecycle

Implemented in [`Encounter.java`](../src/main/java/com/themis/engine/domain/Encounter.java), [`EncounterParticipant.java`](../src/main/java/com/themis/engine/domain/EncounterParticipant.java), and [`EncounterCommandService.java`](../src/main/java/com/themis/engine/application/encounter/EncounterCommandService.java):

- **Lifecycle States ([`EncounterStatus`](../src/main/java/com/themis/engine/domain/EncounterStatus.java)):** `PENDING` → `ACTIVE` → `COMPLETED`.
- **Adding Participants (`PENDING` only):** Rejects duplicate `combatantId` values. For `CombatantType.CHARACTER`, resolves `name` and current `DEXTERITY` modifier from `CharacterStore`. Non-character combatants (`LAIR_ACTION`, `ENVIRONMENT`) require a non-blank `name` and optional `dexterityModifier` (defaults to `0`).
- **Starting (`PENDING` → `ACTIVE`):**
  - Requires at least 1 participant.
  - Refreshes `CHARACTER` Dexterity modifiers from `CharacterStore`.
  - Uses supplied `manualRolls` (`1`–`20`) per `combatantId` or rolls `1d20` for omitted combatants.
  - Sorts participants by: `initiativeTotal` descending → `dexterityModifier` descending → `combatantId` ascending.
  - Sets `currentRound = 1`, `activeParticipantIndex = 0`, and invokes `character.startTurn()` if the first active participant is a `CHARACTER`.
- **Advancing Turns (`ACTIVE` only):** Increments `activeParticipantIndex`, wraps to `0` and increments `currentRound` at the end of the participant list, and triggers `character.startTurn()` when the new active participant is a `CHARACTER`.
- **Removing Participants (`PENDING` or `ACTIVE`):** Updates initiative order and turn index; if removing the final remaining participant from an `ACTIVE` encounter, the encounter transitions automatically to `COMPLETED` (while `PENDING` encounters remain `PENDING`).
- **Ending:** Transitions `PENDING` or `ACTIVE` encounters to `COMPLETED` (calling `end()` on an already `COMPLETED` encounter throws `IllegalStateException`).

---

## 10. Current Scope Limitations

The following Pathfinder 1e rules are intentionally not implemented yet (see [Architecture & Logic Roadmap](ARCHITECTURE_AND_LOGIC_ROADMAP.md)):
- Touch AC, flat-footed AC, size modifiers, combat maneuvers (`CMB`/`CMD`), and attacks of opportunity.
- Damage types, damage reduction (DR), energy resistances, immunities, and vulnerabilities.
- Nonlethal damage, temporary hit points, stabilization/dying rules, and ability score damage/drain.
- Multiclass spellcasting progressions, individual prepared/known spell tracking, and saving-throw resolution against spells.
- Grid/spatial positioning, reach, cover, and concealment.
