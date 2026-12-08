package com.themis.engine.infrastructure.security;

/**
 * Strategy interface for tracking and enforcing per-client request rate limits.
 */
public interface RateLimitBackend {
    RateLimitDecision tryConsume(String clientKey);
}
