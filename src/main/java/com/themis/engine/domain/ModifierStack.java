package com.themis.engine.domain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Manages a stack of active modifiers and resolves their total value
 * based on Pathfinder 1e stacking rules.
 */
public class ModifierStack implements java.io.Serializable {
    private static final long serialVersionUID = 1L;

    private final List<Modifier> modifiers = new ArrayList<>();

    /**
     * Adds a modifier to the stack.
     * @param modifier the modifier to add, must not be null.
     */
    public void add(Modifier modifier) {
        if (modifier == null) {
            throw new IllegalArgumentException("Modifier cannot be null");
        }
        modifiers.add(modifier);
    }

    /**
     * Removes a modifier from the stack.
     * @param modifier the modifier to remove.
     */
    public void remove(Modifier modifier) {
        modifiers.remove(modifier);
    }

    /**
     * Returns an immutable view of the active modifiers in this stack.
     */
    public List<Modifier> getModifiers() {
        return List.copyOf(modifiers);
    }

    private record SourceKey(String id, SourceType type) {}

    /**
     * Alias for {@link #getTotal()} returning the resolved effective modifier value.
     */
    public int getEffectiveValue() {
        return getTotal();
    }

    /**
     * Evaluates all active modifiers in this stack and returns both the effective total
     * and an audit breakdown of applied and suppressed modifiers.
     */
    public ModifierStackEvaluation evaluate() {
        if (modifiers.isEmpty()) {
            return new ModifierStackEvaluation(0, List.of(), List.of());
        }

        Map<ModifierType, List<Modifier>> groupedByType = modifiers.stream()
            .collect(Collectors.groupingBy(Modifier::type, LinkedHashMap::new, Collectors.toList()));

        int total = 0;
        List<Modifier> applied = new ArrayList<>();
        List<SuppressedModifier> suppressed = new ArrayList<>();

        for (Map.Entry<ModifierType, List<Modifier>> entry : groupedByType.entrySet()) {
            ModifierType type = entry.getKey();
            List<Modifier> mods = entry.getValue();

            Map<SourceKey, List<Modifier>> groupedBySource = mods.stream()
                .collect(Collectors.groupingBy(
                    m -> new SourceKey(m.source().id(), m.source().type()),
                    LinkedHashMap::new,
                    Collectors.toList()
                ));

            List<Modifier> sourceBonusWinners = new ArrayList<>();
            List<Modifier> sourcePenaltyWinners = new ArrayList<>();

            for (List<Modifier> sourceMods : groupedBySource.values()) {
                List<Modifier> positives = new ArrayList<>();
                List<Modifier> negatives = new ArrayList<>();

                for (Modifier mod : sourceMods) {
                    if (mod.value() == 0) {
                        suppressed.add(new SuppressedModifier(
                            mod,
                            SuppressionReason.ZERO_VALUE,
                            "Zero-value " + type + " modifier from " + mod.source().name() + " has no effect"
                        ));
                    } else if (mod.value() > 0) {
                        positives.add(mod);
                    } else {
                        negatives.add(mod);
                    }
                }

                if (!positives.isEmpty()) {
                    Modifier bonusWinner = positives.get(0);
                    for (int i = 1; i < positives.size(); i++) {
                        if (positives.get(i).value() > bonusWinner.value()) {
                            bonusWinner = positives.get(i);
                        }
                    }
                    sourceBonusWinners.add(bonusWinner);
                    for (Modifier candidate : positives) {
                        if (candidate != bonusWinner) {
                            suppressed.add(new SuppressedModifier(
                                candidate,
                                SuppressionReason.SAME_SOURCE_DOES_NOT_STACK,
                                "Same-source " + type + " bonus superseded by +"
                                    + bonusWinner.value() + " from " + bonusWinner.source().name()
                            ));
                        }
                    }
                }

                if (!negatives.isEmpty()) {
                    Modifier penaltyWinner = negatives.get(0);
                    for (int i = 1; i < negatives.size(); i++) {
                        if (negatives.get(i).value() < penaltyWinner.value()) {
                            penaltyWinner = negatives.get(i);
                        }
                    }
                    sourcePenaltyWinners.add(penaltyWinner);
                    for (Modifier candidate : negatives) {
                        if (candidate != penaltyWinner) {
                            suppressed.add(new SuppressedModifier(
                                candidate,
                                SuppressionReason.SAME_SOURCE_DOES_NOT_STACK,
                                "Same-source " + type + " penalty superseded by "
                                    + penaltyWinner.value() + " from " + penaltyWinner.source().name()
                            ));
                        }
                    }
                }
            }

            if (type.isStackable()) {
                for (Modifier bonus : sourceBonusWinners) {
                    applied.add(bonus);
                    total += bonus.value();
                }
                for (Modifier penalty : sourcePenaltyWinners) {
                    applied.add(penalty);
                    total += penalty.value();
                }
            } else {
                if (!sourceBonusWinners.isEmpty()) {
                    Modifier globalBonusWinner = sourceBonusWinners.get(0);
                    for (int i = 1; i < sourceBonusWinners.size(); i++) {
                        if (sourceBonusWinners.get(i).value() > globalBonusWinner.value()) {
                            globalBonusWinner = sourceBonusWinners.get(i);
                        }
                    }
                    applied.add(globalBonusWinner);
                    total += globalBonusWinner.value();
                    for (Modifier candidate : sourceBonusWinners) {
                        if (candidate != globalBonusWinner) {
                            suppressed.add(new SuppressedModifier(
                                candidate,
                                SuppressionReason.NON_STACKING_TYPE_SUPERSEDED,
                                "Non-stackable " + type + " bonus superseded by +"
                                    + globalBonusWinner.value() + " from " + globalBonusWinner.source().name()
                            ));
                        }
                    }
                }

                if (!sourcePenaltyWinners.isEmpty()) {
                    Modifier globalPenaltyWinner = sourcePenaltyWinners.get(0);
                    for (int i = 1; i < sourcePenaltyWinners.size(); i++) {
                        if (sourcePenaltyWinners.get(i).value() < globalPenaltyWinner.value()) {
                            globalPenaltyWinner = sourcePenaltyWinners.get(i);
                        }
                    }
                    applied.add(globalPenaltyWinner);
                    total += globalPenaltyWinner.value();
                    for (Modifier candidate : sourcePenaltyWinners) {
                        if (candidate != globalPenaltyWinner) {
                            suppressed.add(new SuppressedModifier(
                                candidate,
                                SuppressionReason.NON_STACKING_TYPE_SUPERSEDED,
                                "Non-stackable " + type + " penalty superseded by "
                                    + globalPenaltyWinner.value() + " from " + globalPenaltyWinner.source().name()
                            ));
                        }
                    }
                }
            }
        }

        return new ModifierStackEvaluation(total, applied, suppressed);
    }

    /**
     * Calculates the total value of all active modifiers in the stack.
     * Enforces the following rules:
     * 1. Modifiers from the same source identity (source id + source type) do not stack
     *    within the same modifier type; only the highest positive bonus and worst negative
     *    penalty apply per source.
     * 2. Stackable modifier types (e.g., DODGE, UNTYPED) sum resolved values across distinct sources.
     * 3. Non-stackable modifier types (e.g., ENHANCEMENT, MORALE, ARMOR, DEXTERITY):
     *    - The highest positive bonus applies.
     *    - The worst (most negative) penalty applies.
     *    - Both the highest bonus and worst penalty apply (they net out).
     */
    public int getTotal() {
        if (modifiers.isEmpty()) {
            return 0;
        }
        return evaluate().total();
    }
}
