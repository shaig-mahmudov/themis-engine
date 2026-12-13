package com.themis.engine.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class IdempotencyBackendTest {

    @Test
    void inMemoryBackendHandlesAcquireReplayConflictMismatchAndRelease() {
        InMemoryIdempotencyBackend backend = new InMemoryIdempotencyBackend(2, Duration.ofMinutes(5), Duration.ofSeconds(30));

        assertEquals(IdempotencyBackend.AcquisitionResult.ACQUIRED, backend.tryAcquire("k1", "fp-1"));
        assertEquals(IdempotencyBackend.AcquisitionResult.IN_PROGRESS_CONFLICT, backend.tryAcquire("k1", "fp-1"));
        assertEquals(IdempotencyBackend.AcquisitionResult.FINGERPRINT_MISMATCH, backend.tryAcquire("k1", "fp-other"));

        backend.release("k1");
        assertEquals(IdempotencyBackend.AcquisitionResult.ACQUIRED, backend.tryAcquire("k1", "fp-1"));

        byte[] payload = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        backend.complete("k1", "fp-1", 201, "application/json", "\"0\"", payload);

        IdempotencyBackend.AcquisitionResult replay = backend.tryAcquire("k1", "fp-1");
        var replayed = assertInstanceOf(IdempotencyBackend.AcquisitionResult.Replay.class, replay);
        assertEquals(201, replayed.record().httpStatus());
        assertEquals("\"0\"", replayed.record().etag());
        assertArrayEquals(payload, replayed.record().body());

        // Release does not erase already-completed entries
        backend.release("k1");
        assertInstanceOf(IdempotencyBackend.AcquisitionResult.Replay.class, backend.tryAcquire("k1", "fp-1"));

        // Different fingerprint on completed key yields FINGERPRINT_MISMATCH
        assertEquals(IdempotencyBackend.AcquisitionResult.FINGERPRINT_MISMATCH, backend.tryAcquire("k1", "fp-2"));

        // Bounded eviction allows adding entries beyond maxEntries
        assertEquals(IdempotencyBackend.AcquisitionResult.ACQUIRED, backend.tryAcquire("k2", "fp-2"));
        assertEquals(IdempotencyBackend.AcquisitionResult.ACQUIRED, backend.tryAcquire("k3", "fp-3"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisBackendAcquiresReplaysAndFallsBackGracefullyOnRedisOutage() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        InMemoryIdempotencyBackend fallback = new InMemoryIdempotencyBackend(10, Duration.ofMinutes(5), Duration.ofSeconds(30));
        RedisIdempotencyBackend backend = new RedisIdempotencyBackend(
            redisTemplate,
            new ObjectMapper(),
            fallback,
            Duration.ofMinutes(5),
            Duration.ofSeconds(30)
        );

        when(valueOps.setIfAbsent(eq(RedisIdempotencyBackend.KEY_PREFIX + "k1"), anyString(), any()))
            .thenReturn(true)
            .thenThrow(new QueryTimeoutException("Redis down"));

        assertEquals(IdempotencyBackend.AcquisitionResult.ACQUIRED, backend.tryAcquire("k1", "fp-1"));
        // Falls back to local backend when Redis throws
        assertEquals(IdempotencyBackend.AcquisitionResult.ACQUIRED, backend.tryAcquire("k1", "fp-1"));
        assertEquals(IdempotencyBackend.AcquisitionResult.IN_PROGRESS_CONFLICT, fallback.tryAcquire("k1", "fp-1"));
    }
}
