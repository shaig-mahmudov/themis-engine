package com.themis.engine.infrastructure.security;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Lock-free fast-path in-memory Bucket4j rate limiter with bounded client tracking.
 * Evicts idle/expired buckets first so active rate-limited clients are not trivially reset.
 */
public class InMemoryRateLimitBackend implements RateLimitBackend {

    public static final int DEFAULT_CAPACITY = 100;
    public static final Duration DEFAULT_REFILL_PERIOD = Duration.ofMinutes(1);

    private final int maxClients;
    private final int capacity;
    private final Duration refillPeriod;
    private final ConcurrentHashMap<String, BucketEntry> entries = new ConcurrentHashMap<>();
    private final Object evictionLock = new Object();

    public InMemoryRateLimitBackend(int maxClients) {
        this(maxClients, DEFAULT_CAPACITY, DEFAULT_REFILL_PERIOD);
    }

    public InMemoryRateLimitBackend(int maxClients, int capacity, Duration refillPeriod) {
        if (maxClients < 1) {
            throw new IllegalArgumentException("Rate-limit max clients must be at least 1");
        }
        if (capacity < 1) {
            throw new IllegalArgumentException("Rate-limit capacity must be at least 1");
        }
        if (refillPeriod == null || refillPeriod.isNegative() || refillPeriod.isZero()) {
            throw new IllegalArgumentException("Rate-limit refill period must be positive");
        }
        this.maxClients = maxClients;
        this.capacity = capacity;
        this.refillPeriod = refillPeriod;
    }

    @Override
    public RateLimitDecision tryConsume(String clientKey) {
        long now = System.nanoTime();
        BucketEntry entry = entries.get(clientKey);
        if (entry == null) {
            evictIfAtCapacity(now);
            entry = entries.computeIfAbsent(clientKey, ignored -> new BucketEntry(createBucket(), now));
        }
        entry.touch(now);

        ConsumptionProbe probe = entry.bucket.tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            return new RateLimitDecision(true, probe.getRemainingTokens(), 0L);
        }

        long nanosToWait = probe.getNanosToWaitForRefill();
        long retryAfterSeconds = Math.max(1L, (nanosToWait + 999_999_999L) / 1_000_000_000L);
        return new RateLimitDecision(false, 0L, retryAfterSeconds);
    }

    private Bucket createBucket() {
        Bandwidth limit = Bandwidth.builder()
            .capacity(capacity)
            .refillIntervally(capacity, refillPeriod)
            .build();
        return Bucket.builder()
            .addLimit(limit)
            .build();
    }

    private void evictIfAtCapacity(long nowNanos) {
        if (entries.size() < maxClients) {
            return;
        }
        synchronized (evictionLock) {
            if (entries.size() < maxClients) {
                return;
            }
            long expiryThresholdNanos = refillPeriod.toNanos();
            entries.entrySet().removeIf(e -> (nowNanos - e.getValue().lastSeenNanos()) >= expiryThresholdNanos);

            while (entries.size() >= maxClients) {
                String oldestKey = null;
                long oldestSeen = Long.MAX_VALUE;
                for (Map.Entry<String, BucketEntry> e : entries.entrySet()) {
                    long seen = e.getValue().lastSeenNanos();
                    if (seen < oldestSeen) {
                        oldestSeen = seen;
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

    private static final class BucketEntry {
        private final Bucket bucket;
        private final AtomicLong lastSeenNanos;

        private BucketEntry(Bucket bucket, long nowNanos) {
            this.bucket = bucket;
            this.lastSeenNanos = new AtomicLong(nowNanos);
        }

        private void touch(long nowNanos) {
            lastSeenNanos.lazySet(nowNanos);
        }

        private long lastSeenNanos() {
            return lastSeenNanos.get();
        }
    }
}
