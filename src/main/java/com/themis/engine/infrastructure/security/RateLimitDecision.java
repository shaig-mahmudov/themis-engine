package com.themis.engine.infrastructure.security;

/**
 * Outcome of a single rate-limit token consumption attempt.
 */
public record RateLimitDecision(
    boolean allowed,
    long remainingTokens,
    long retryAfterSeconds
) {
}
