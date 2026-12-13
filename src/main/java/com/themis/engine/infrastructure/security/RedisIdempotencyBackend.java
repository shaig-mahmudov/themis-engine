package com.themis.engine.infrastructure.security;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.io.IOException;
import java.time.Duration;

/**
 * Distributed Redis-backed {@link IdempotencyBackend} with atomic {@code SET NX} in-flight
 * locking and graceful fallback to an in-memory backend when Redis is unavailable.
 */
public class RedisIdempotencyBackend implements IdempotencyBackend {

    public static final String KEY_PREFIX = "themis:idempotency:v1:";

    private static final Logger log = LoggerFactory.getLogger(RedisIdempotencyBackend.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final IdempotencyBackend fallback;
    private final Duration completedTtl;
    private final Duration inProgressTtl;

    public RedisIdempotencyBackend(
        StringRedisTemplate redisTemplate,
        ObjectMapper objectMapper,
        IdempotencyBackend fallback,
        Duration completedTtl,
        Duration inProgressTtl
    ) {
        if (redisTemplate == null) {
            throw new IllegalArgumentException("StringRedisTemplate cannot be null");
        }
        if (objectMapper == null) {
            throw new IllegalArgumentException("ObjectMapper cannot be null");
        }
        if (fallback == null) {
            throw new IllegalArgumentException("Fallback IdempotencyBackend cannot be null");
        }
        if (completedTtl == null || completedTtl.isNegative() || completedTtl.isZero()) {
            throw new IllegalArgumentException("Idempotency completed TTL must be positive");
        }
        if (inProgressTtl == null || inProgressTtl.isNegative() || inProgressTtl.isZero()) {
            throw new IllegalArgumentException("Idempotency in-progress TTL must be positive");
        }
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.fallback = fallback;
        this.completedTtl = completedTtl;
        this.inProgressTtl = inProgressTtl;
    }

    @Override
    public AcquisitionResult tryAcquire(String compositeKey, String requestFingerprint) {
        String redisKey = KEY_PREFIX + compositeKey;
        IdempotencyRecord inProgress = new IdempotencyRecord(
            IdempotencyRecord.Status.IN_PROGRESS,
            requestFingerprint,
            0,
            null,
            null,
            null
        );
        String inProgressJson = serialize(inProgress);

        try {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(redisKey, inProgressJson, inProgressTtl);
            if (Boolean.TRUE.equals(acquired)) {
                return AcquisitionResult.ACQUIRED;
            }

            String existingJson = redisTemplate.opsForValue().get(redisKey);
            if (existingJson == null) {
                Boolean retriedAcquire = redisTemplate.opsForValue().setIfAbsent(redisKey, inProgressJson, inProgressTtl);
                if (Boolean.TRUE.equals(retriedAcquire)) {
                    return AcquisitionResult.ACQUIRED;
                }
                existingJson = redisTemplate.opsForValue().get(redisKey);
                if (existingJson == null) {
                    return AcquisitionResult.IN_PROGRESS_CONFLICT;
                }
            }

            IdempotencyRecord existing = deserialize(existingJson);
            if (!existing.requestFingerprint().equals(requestFingerprint)) {
                return AcquisitionResult.FINGERPRINT_MISMATCH;
            }
            if (existing.state() == IdempotencyRecord.Status.IN_PROGRESS) {
                return AcquisitionResult.IN_PROGRESS_CONFLICT;
            }
            return new AcquisitionResult.Replay(existing);
        } catch (DataAccessException ex) {
            log.warn("Redis unavailable during idempotency check; falling back to local backend: {}", ex.getMessage());
            return fallback.tryAcquire(compositeKey, requestFingerprint);
        } catch (IOException ex) {
            log.warn("Failed to deserialize idempotency entry from Redis; falling back to local backend: {}", ex.getMessage());
            return fallback.tryAcquire(compositeKey, requestFingerprint);
        }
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
        String redisKey = KEY_PREFIX + compositeKey;
        IdempotencyRecord completed = new IdempotencyRecord(
            IdempotencyRecord.Status.COMPLETED,
            requestFingerprint,
            httpStatus,
            contentType,
            etag,
            body
        );
        String json = serialize(completed);
        try {
            redisTemplate.opsForValue().set(redisKey, json, completedTtl);
        } catch (DataAccessException ex) {
            log.warn("Redis unavailable while storing idempotency response; falling back to local backend: {}", ex.getMessage());
            fallback.complete(compositeKey, requestFingerprint, httpStatus, contentType, etag, body);
        }
    }

    @Override
    public void release(String compositeKey) {
        String redisKey = KEY_PREFIX + compositeKey;
        try {
            String existingJson = redisTemplate.opsForValue().get(redisKey);
            if (existingJson != null) {
                IdempotencyRecord existing = deserialize(existingJson);
                if (existing.state() == IdempotencyRecord.Status.IN_PROGRESS) {
                    redisTemplate.delete(redisKey);
                }
            }
        } catch (DataAccessException | IOException ex) {
            log.warn("Redis unavailable while releasing idempotency lock; falling back to local backend: {}", ex.getMessage());
            fallback.release(compositeKey);
        }
    }

    private String serialize(IdempotencyRecord record) {
        try {
            return objectMapper.writeValueAsString(record);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize IdempotencyRecord", ex);
        }
    }

    private IdempotencyRecord deserialize(String json) throws IOException {
        return objectMapper.readValue(json, IdempotencyRecord.class);
    }
}
