package com.themis.engine.infrastructure.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.List;

/**
 * Distributed Redis-backed fixed-window rate limiter using an atomic Lua script.
 * Falls back to a local {@link RateLimitBackend} if Redis is temporarily unavailable
 * so rate limiting stays enforced without causing a total service outage.
 */
public class RedisRateLimitBackend implements RateLimitBackend {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimitBackend.class);
    private static final String KEY_PREFIX = "themis:ratelimit:";

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> RATE_LIMIT_SCRIPT = createScript();

    private final StringRedisTemplate redisTemplate;
    private final RateLimitBackend fallback;
    private final int capacity;
    private final long windowMillis;

    public RedisRateLimitBackend(StringRedisTemplate redisTemplate, RateLimitBackend fallback) {
        this(
            redisTemplate,
            fallback,
            InMemoryRateLimitBackend.DEFAULT_CAPACITY,
            InMemoryRateLimitBackend.DEFAULT_REFILL_PERIOD
        );
    }

    public RedisRateLimitBackend(
        StringRedisTemplate redisTemplate,
        RateLimitBackend fallback,
        int capacity,
        Duration window
    ) {
        if (redisTemplate == null) {
            throw new IllegalArgumentException("StringRedisTemplate cannot be null");
        }
        if (fallback == null) {
            throw new IllegalArgumentException("Fallback RateLimitBackend cannot be null");
        }
        if (capacity < 1) {
            throw new IllegalArgumentException("Rate-limit capacity must be at least 1");
        }
        if (window == null || window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("Rate-limit window must be positive");
        }
        this.redisTemplate = redisTemplate;
        this.fallback = fallback;
        this.capacity = capacity;
        this.windowMillis = window.toMillis();
    }

    @Override
    public RateLimitDecision tryConsume(String clientKey) {
        String redisKey = KEY_PREFIX + clientKey;
        try {
            @SuppressWarnings("unchecked")
            List<Object> result = redisTemplate.execute(
                RATE_LIMIT_SCRIPT,
                List.of(redisKey),
                String.valueOf(windowMillis)
            );
            if (result == null || result.size() < 2) {
                log.warn("Redis rate-limit script returned unexpected result; falling back to local limiter");
                return fallback.tryConsume(clientKey);
            }
            long currentCount = toLong(result.get(0));
            long ttlMillis = toLong(result.get(1));
            if (currentCount <= capacity) {
                return new RateLimitDecision(true, capacity - currentCount, 0L);
            }
            long retryAfterSeconds = Math.max(1L, (ttlMillis + 999L) / 1000L);
            return new RateLimitDecision(false, 0L, retryAfterSeconds);
        } catch (DataAccessException ex) {
            log.warn("Redis unavailable during rate-limit check; falling back to local limiter: {}", ex.getMessage());
            return fallback.tryConsume(clientKey);
        }
    }

    private static long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.parseLong(String.valueOf(value));
    }

    @SuppressWarnings("rawtypes")
    private static DefaultRedisScript<List> createScript() {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setResultType(List.class);
        script.setScriptText(
            "local current = redis.call('INCR', KEYS[1]) " +
            "if current == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end " +
            "local ttl = redis.call('PTTL', KEYS[1]) " +
            "if ttl < 0 then redis.call('PEXPIRE', KEYS[1], ARGV[1]); ttl = tonumber(ARGV[1]) end " +
            "return {current, ttl}"
        );
        return script;
    }
}
