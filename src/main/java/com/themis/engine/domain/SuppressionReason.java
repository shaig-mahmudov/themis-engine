package com.themis.engine.domain;

/**
 * Classifies why a {@link Modifier} was suppressed when evaluating a {@link ModifierStack}.
 */
public enum SuppressionReason {
    ZERO_VALUE,
    SAME_SOURCE_DOES_NOT_STACK,
    NON_STACKING_TYPE_SUPERSEDED
}
