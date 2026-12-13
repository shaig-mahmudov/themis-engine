package com.themis.engine.infrastructure.security;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded in-memory {@link IdempotencyBackend} used for local/test execution and as a
 * graceful fallback when Redis is temporarily unavailable.
 */
public class InMemoryIdempotencyBackend implements IdempotencyBackend {

    private final int maxEntries;
    private final Duration completedTtl;
    private final Duration inProgressTtl;
    private final ConcurrentHashMap<String, StoredEntry> entries = new ConcurrentHashMap<>();
    private final Object evictionLock = new Object();

    public InMemoryIdempotencyBackend(int maxEntries, Duration completedTtl, Duration inProgressTtl) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("Idempotency max entries must be at least 1");
        }
        if (completedTtl == null || completedTtl.isNegative() || completedTtl.isZero()) {
            throw new IllegalArgumentException("Idempotency completed TTL must be positive");
        }
        if (inProgressTtl == null || inProgressTtl.isNegative() || inProgressTtl.isZero()) {
            throw new IllegalArgumentException("Idempotency in-progress TTL must be positive");
        }
        this.maxEntries = maxEntries;
        this.completedTtl = completedTtl;
        this.inProgressTtl = inProgressTtl;
    }

    @Override
    public AcquisitionResult tryAcquire(String compositeKey, String requestFingerprint) {
        long now = System.nanoTime();
        evictIfAtCapacity(now);

        AcquisitionResult[] resultHolder = new AcquisitionResult[1];
        entries.compute(compositeKey, (key, existing) -> {
            if (existing == null || existing.isExpired(now)) {
                IdempotencyRecord inProgress = new IdempotencyRecord(
                    IdempotencyRecord.Status.IN_PROGRESS,
                    requestFingerprint,
                    0,
                    null,
                    null,
                    null
                );
                resultHolder[0] = AcquisitionResult.ACQUIRED;
                return new StoredEntry(inProgress, now + inProgressTtl.toNanos());
            }

            IdempotencyRecord record = existing.record();
            if (!record.requestFingerprint().equals(requestFingerprint)) {
                resultHolder[0] = AcquisitionResult.FINGERPRINT_MISMATCH;
                return existing;
            }
            if (record.state() == IdempotencyRecord.Status.IN_PROGRESS) {
                resultHolder[0] = AcquisitionResult.IN_PROGRESS_CONFLICT;
                return existing;
            }
            resultHolder[0] = new AcquisitionResult.Replay(record);
            return existing;
        });

        return resultHolder[0];
    }

    @Override
    public void complete(
        String compositeKey,
        String requestFingerprint,
        int httpStatus,
        String contentType,
        String etag,
        byte[] body
    ) {
        long now = System.nanoTime();
        evictIfAtCapacity(now);
        IdempotencyRecord completed = new IdempotencyRecord(
            IdempotencyRecord.Status.COMPLETED,
            requestFingerprint,
            httpStatus,
            contentType,
            etag,
            body
        );
        entries.put(compositeKey, new StoredEntry(completed, now + completedTtl.toNanos()));
    }

    @Override
    public void release(String compositeKey) {
        entries.computeIfPresent(compositeKey, (key, existing) ->
            existing.record().state() == IdempotencyRecord.Status.IN_PROGRESS ? null : existing
        );
    }

    private void evictIfAtCapacity(long nowNanos) {
        if (entries.size() < maxEntries) {
            return;
        }
        synchronized (evictionLock) {
            if (entries.size() < maxEntries) {
                return;
            }
            entries.entrySet().removeIf(e -> e.getValue().isExpired(nowNanos));

            while (entries.size() >= maxEntries) {
                String oldestKey = null;
                long oldestExpiry = Long.MAX_VALUE;
                for (Map.Entry<String, StoredEntry> e : entries.entrySet()) {
                    long expiresAt = e.getValue().expiresAtNanos();
                    if (expiresAt < oldestExpiry) {
                        oldestExpiry = expiresAt;
                        oldestKey = e.getKey();
                    }
                }
                if (oldestKey == null) {
                    break;
                }
                entries.remove(oldestKey);
            }
        }
    }

    private record StoredEntry(IdempotencyRecord record, long expiresAtNanos) {
        boolean isExpired(long nowNanos) {
            return nowNanos - expiresAtNanos >= 0L;
        }
    }
}
