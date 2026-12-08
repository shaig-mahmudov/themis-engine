package com.themis.engine.domain;

import java.util.ArrayList;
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

        Map<ModifierType, List<Modifier>> groupedByType = modifiers.stream()
                .collect(Collectors.groupingBy(Modifier::type));

        int total = 0;

        for (Map.Entry<ModifierType, List<Modifier>> entry : groupedByType.entrySet()) {
            ModifierType type = entry.getKey();
            List<Modifier> mods = entry.getValue();

            // Group by source identity (id + SourceType) within this modifier type
            // so identical sources never stack even if display names differ.
            Map<SourceKey, List<Modifier>> groupedBySource = mods.stream()
                    .collect(Collectors.groupingBy(m -> new SourceKey(m.source().id(), m.source().type())));

            List<Integer> resolvedPositiveBonuses = new ArrayList<>();
            List<Integer> resolvedNegativePenalties = new ArrayList<>();

            for (List<Modifier> sourceMods : groupedBySource.values()) {
                int maxBonus = sourceMods.stream()
                        .filter(m -> m.value() > 0)
                        .mapToInt(Modifier::value)
                        .max()
                        .orElse(0);

                int minPenalty = sourceMods.stream()
                        .filter(m -> m.value() < 0)
                        .mapToInt(Modifier::value)
                        .min()
                        .orElse(0);

                if (maxBonus > 0) {
                    resolvedPositiveBonuses.add(maxBonus);
                }
                if (minPenalty < 0) {
                    resolvedNegativePenalties.add(minPenalty);
                }
            }

            if (type.isStackable()) {
                total += resolvedPositiveBonuses.stream().mapToInt(Integer::intValue).sum();
                total += resolvedNegativePenalties.stream().mapToInt(Integer::intValue).sum();
            } else {
                int maxBonus = resolvedPositiveBonuses.stream()
                        .mapToInt(Integer::intValue)
                        .max()
                        .orElse(0);

                int minPenalty = resolvedNegativePenalties.stream()
                        .mapToInt(Integer::intValue)
                        .min()
                        .orElse(0);

                total += maxBonus + minPenalty;
            }
        }

        return total;
    }
}
