package com.themis.engine.domain;

/**
 * Tracks cumulative damage, consciousness, and death threshold state for a character (ADR-003).
 */
public final class HealthState implements java.io.Serializable {
    private static final long serialVersionUID = 1L;

    private int currentDamage = 0;

    public int getCurrentDamage() {
        return currentDamage;
    }

    public int getCurrentHitPoints(int maxHitPoints) {
        return maxHitPoints - currentDamage;
    }

    public void damage(int amount, int maxHitPoints, int constitutionScore) {
        if (amount < 0) {
            throw new IllegalArgumentException("Damage amount cannot be negative");
        }
        long maxDamage = Math.max(0L, (long) maxHitPoints + constitutionScore);
        long nextDamage = (long) currentDamage + amount;
        currentDamage = (int) Math.clamp(nextDamage, 0L, maxDamage);
    }

    public void heal(int amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Healing amount cannot be negative");
        }
        currentDamage = Math.max(0, currentDamage - amount);
    }

    /**
     * Restores persisted cumulative damage directly without re-clamping against
     * current Constitution or max-HP modifiers.
     */
    public void restoreCurrentDamage(int currentDamage) {
        if (currentDamage < 0) {
            throw new IllegalArgumentException("Current damage cannot be negative");
        }
        this.currentDamage = currentDamage;
    }

    public void resetDamage() {
        this.currentDamage = 0;
    }

    public boolean isConscious(int maxHitPoints) {
        return getCurrentHitPoints(maxHitPoints) >= 0;
    }

    public boolean isDead(int maxHitPoints, int constitutionScore) {
        return getCurrentHitPoints(maxHitPoints) <= -constitutionScore;
    }
}
