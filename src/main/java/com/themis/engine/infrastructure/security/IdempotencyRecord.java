package com.themis.engine.infrastructure.security;

/**
 * Snapshot stored for an {@code Idempotency-Key} entry representing either an in-flight
 * execution or a completed HTTP response eligible for deterministic replay.
 */
public record IdempotencyRecord(
    Status state,
    String requestFingerprint,
    int httpStatus,
    String contentType,
    String etag,
    byte[] body
) {
    public IdempotencyRecord {
        body = body == null ? new byte[0] : body.clone();
    }

    @Override
    public byte[] body() {
        return body.clone();
    }

    public enum Status {
        IN_PROGRESS,
        COMPLETED
    }
}
