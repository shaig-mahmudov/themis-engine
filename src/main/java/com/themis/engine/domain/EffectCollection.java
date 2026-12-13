package com.themis.engine.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * Manages active status {@link Condition}s and round-based expiration for a {@link Character}.
 */
public final class EffectCollection implements java.io.Serializable {
    private static final long serialVersionUID = 1L;

    private final List<Condition> activeConditions = new ArrayList<>();

    public List<Condition> getActiveConditions() {
        return List.copyOf(activeConditions);
    }

    public void applyCondition(Condition condition, StatBlock statBlock) {
        if (condition == null) {
            throw new IllegalArgumentException("Cannot apply null condition");
        }
        removeConditionById(condition.id(), statBlock);
        activeConditions.add(condition);
        statBlock.applyModifiers(condition.modifiers());
    }

    public boolean removeConditionById(String conditionId, StatBlock statBlock) {
        if (conditionId == null || conditionId.isBlank()) {
            throw new IllegalArgumentException("Cannot remove null or blank condition ID");
        }
        Condition stored = activeConditions.stream()
            .filter(c -> c.id().equals(conditionId))
            .findFirst()
            .orElse(null);
        return stored != null && removeCondition(stored, statBlock);
    }

    public boolean removeCondition(Condition condition, StatBlock statBlock) {
        if (condition == null) {
            throw new IllegalArgumentException("Cannot remove null condition");
        }
        Condition stored = activeConditions.stream()
            .filter(c -> c.id().equals(condition.id()))
            .findFirst()
            .orElse(null);

        if (stored != null && activeConditions.remove(stored)) {
            statBlock.removeModifiers(stored.modifiers());
            return true;
        }
        return false;
    }

    /**
     * Decrements timed conditions by one round, removing expired ones and returning the
     * list of conditions that expired on this tick.
     */
    public List<Condition> tickRoundOnTurnStart(StatBlock statBlock) {
        List<Condition> expired = new ArrayList<>();
        List<Condition> toUpdate = new ArrayList<>();

        for (Condition cond : activeConditions) {
            if (cond.durationRounds() != null) {
                int remaining = cond.durationRounds() - 1;
                if (remaining <= 0) {
                    expired.add(cond);
                } else {
                    toUpdate.add(cond.withDuration(remaining));
                }
            }
        }

        for (Condition cond : expired) {
            removeCondition(cond, statBlock);
        }

        for (Condition updated : toUpdate) {
            for (int i = 0; i < activeConditions.size(); i++) {
                if (activeConditions.get(i).id().equals(updated.id())) {
                    activeConditions.set(i, updated);
                    break;
                }
            }
        }

        return List.copyOf(expired);
    }
}
