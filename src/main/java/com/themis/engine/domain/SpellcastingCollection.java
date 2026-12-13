package com.themis.engine.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Holds one or more spellcasting progressions keyed by source/progression ID,
 * while preserving single-progression compatibility via {@link #DEFAULT_PROGRESSION_ID}.
 */
public final class SpellcastingCollection implements java.io.Serializable {
    private static final long serialVersionUID = 1L;

    public static final String DEFAULT_PROGRESSION_ID = "default";

    private final Map<String, SpellcastingFeature> progressions = new LinkedHashMap<>();

    public SpellcastingFeature getPrimaryFeature() {
        SpellcastingFeature defaultFeature = progressions.get(DEFAULT_PROGRESSION_ID);
        if (defaultFeature != null) {
            return defaultFeature;
        }
        return progressions.values().stream().findFirst().orElse(null);
    }

    public void setPrimaryFeature(SpellcastingFeature feature) {
        if (feature == null) {
            progressions.remove(DEFAULT_PROGRESSION_ID);
        } else {
            progressions.put(DEFAULT_PROGRESSION_ID, feature);
        }
    }

    public void putProgression(String progressionId, SpellcastingFeature feature) {
        String key = normalizeProgressionId(progressionId);
        if (feature == null) {
            throw new IllegalArgumentException("SpellcastingFeature cannot be null");
        }
        progressions.put(key, feature);
    }

    public boolean removeProgression(String progressionId) {
        String key = normalizeProgressionId(progressionId);
        return progressions.remove(key) != null;
    }

    public SpellcastingFeature getProgression(String progressionId) {
        String key = normalizeProgressionId(progressionId);
        return progressions.get(key);
    }

    public Map<String, SpellcastingFeature> getProgressions() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(progressions));
    }

    public void consumeSlot(String progressionId, int spellLevel) {
        SpellcastingFeature feature = getProgression(progressionId);
        if (feature == null) {
            throw new IllegalStateException("Character has no spellcasting progression configured: " + progressionId);
        }
        feature.consumeSlot(spellLevel);
    }

    public int calculateSaveDC(String progressionId, int spellLevel, StatBlock statBlock) {
        SpellcastingFeature feature = getProgression(progressionId);
        if (feature == null) {
            throw new IllegalStateException("Character has no spellcasting progression configured: " + progressionId);
        }
        int modifier = statBlock.getAttributeModifier(feature.getCastingAttribute());
        return feature.calculateSaveDC(spellLevel, modifier);
    }

    public void restAndRecoverAll() {
        for (SpellcastingFeature feature : progressions.values()) {
            feature.restAndRecover();
        }
    }

    private static String normalizeProgressionId(String progressionId) {
        if (progressionId == null || progressionId.isBlank()) {
            throw new IllegalArgumentException("Spellcasting progression ID cannot be null or blank");
        }
        return progressionId;
    }
}
