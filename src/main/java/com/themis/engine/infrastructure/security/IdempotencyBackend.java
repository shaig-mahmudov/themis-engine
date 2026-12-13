package com.themis.engine.infrastructure.security;

/**
 * Storage backend abstraction tracking HTTP {@code Idempotency-Key} execution state and cached responses.
 */
public interface IdempotencyBackend {

    AcquisitionResult tryAcquire(String compositeKey, String requestFingerprint);

    void complete(
        String compositeKey,
        String requestFingerprint,
        int httpStatus,
        String contentType,
        String etag,
        byte[] body
    );

    void release(String compositeKey);

    sealed interface AcquisitionResult permits
        AcquisitionResult.Acquired,
        AcquisitionResult.InProgressConflict,
        AcquisitionResult.FingerprintMismatch,
        AcquisitionResult.Replay {

        AcquisitionResult.Acquired ACQUIRED = new Acquired();
        AcquisitionResult.InProgressConflict IN_PROGRESS_CONFLICT = new InProgressConflict();
        AcquisitionResult.FingerprintMismatch FINGERPRINT_MISMATCH = new FingerprintMismatch();

        record Acquired() implements AcquisitionResult {}

        record InProgressConflict() implements AcquisitionResult {}

        record FingerprintMismatch() implements AcquisitionResult {}

        record Replay(IdempotencyRecord record) implements AcquisitionResult {}
    }
}
