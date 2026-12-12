package com.themis.engine.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class RateLimitBackendTest {

    @Test
    void getClientIpIgnoresForwardedHeaderWhenDisabled() {
        RateLimitFilter filter = new RateLimitFilter(
            new InMemoryRateLimitBackend(10),
            false,
            1,
            new ObjectMapper().findAndRegisterModules()
        );
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.5");
        request.addHeader("X-Forwarded-For", "203.0.113.10");

        assertEquals("10.0.0.5", filter.getClientIp(request));
    }

    @Test
    void getClientIpSelectsRightmostTrustedHopIgnoringSpoofedPrefix() {
        RateLimitFilter singleHopFilter = new RateLimitFilter(
            new InMemoryRateLimitBackend(10),
            true,
            1,
            new ObjectMapper().findAndRegisterModules()
        );
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.5");
        request.addHeader("X-Forwarded-For", "1.2.3.4, , 198.51.100.42");

        assertEquals("198.51.100.42", singleHopFilter.getClientIp(request));

        RateLimitFilter twoHopFilter = new RateLimitFilter(
            new InMemoryRateLimitBackend(10),
            true,
            2,
            new ObjectMapper().findAndRegisterModules()
        );
        MockHttpServletRequest multiHopRequest = new MockHttpServletRequest();
        multiHopRequest.setRemoteAddr("10.0.0.5");
        multiHopRequest.addHeader("X-Forwarded-For", "1.2.3.4, 198.51.100.42, 10.10.0.1");

        assertEquals("198.51.100.42", twoHopFilter.getClientIp(multiHopRequest));
    }

    @Test
    void inMemoryBackendEnforcesCapacityAndBoundedClientEviction() {
        InMemoryRateLimitBackend backend = new InMemoryRateLimitBackend(2, 2, Duration.ofMinutes(1));

        RateLimitDecision first = backend.tryConsume("client-a");
        assertTrue(first.allowed());
        assertEquals(1L, first.remainingTokens());

        RateLimitDecision second = backend.tryConsume("client-a");
        assertTrue(second.allowed());
        assertEquals(0L, second.remainingTokens());

        RateLimitDecision blocked = backend.tryConsume("client-a");
        assertFalse(blocked.allowed());
        assertEquals(0L, blocked.remainingTokens());
        assertTrue(blocked.retryAfterSeconds() >= 1L);

        // Adding additional clients stays bounded without throwing
        assertTrue(backend.tryConsume("client-b").allowed());
        assertTrue(backend.tryConsume("client-c").allowed());
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisBackendTracksWindowAndFallsBackWhenRedisFails() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        InMemoryRateLimitBackend fallback = new InMemoryRateLimitBackend(10, 2, Duration.ofMinutes(1));
        RedisRateLimitBackend backend = new RedisRateLimitBackend(redisTemplate, fallback, 2, Duration.ofMinutes(1));

        when(redisTemplate.execute(any(RedisScript.class), anyList(), any()))
            .thenReturn(List.of(1L, 59_500L))
            .thenReturn(List.of(3L, 12_200L))
            .thenThrow(new QueryTimeoutException("Redis down"));

        RateLimitDecision allowed = backend.tryConsume("198.51.100.1");
        assertTrue(allowed.allowed());
        assertEquals(1L, allowed.remainingTokens());
        assertEquals(0L, allowed.retryAfterSeconds());

        RateLimitDecision denied = backend.tryConsume("198.51.100.1");
        assertFalse(denied.allowed());
        assertEquals(0L, denied.remainingTokens());
        assertEquals(13L, denied.retryAfterSeconds());

        // When Redis fails, falls back gracefully to local in-memory limiter
        RateLimitDecision fallbackAllowed = backend.tryConsume("198.51.100.1");
        assertTrue(fallbackAllowed.allowed());
        assertEquals(1L, fallbackAllowed.remainingTokens());
    }

    @Test
    void rateLimitFilterAlignsPublicPathExemptionsWithOpenApiVisibility() {
        RateLimitFilter openApiPublicFilter = new RateLimitFilter(
            new InMemoryRateLimitBackend(10),
            false,
            1,
            new ObjectMapper().findAndRegisterModules(),
            true,
            100,
            Duration.ofMinutes(1)
        );
        RateLimitFilter openApiPrivateFilter = new RateLimitFilter(
            new InMemoryRateLimitBackend(10),
            false,
            1,
            new ObjectMapper().findAndRegisterModules(),
            false,
            100,
            Duration.ofMinutes(1)
        );

        MockHttpServletRequest healthReq = new MockHttpServletRequest("GET", "/actuator/health");
        MockHttpServletRequest prometheusReq = new MockHttpServletRequest("GET", "/actuator/prometheus");
        MockHttpServletRequest openApiReq = new MockHttpServletRequest("GET", "/v3/api-docs");

        assertTrue(openApiPublicFilter.shouldNotFilter(healthReq));
        assertFalse(openApiPublicFilter.shouldNotFilter(prometheusReq));
        assertTrue(openApiPublicFilter.shouldNotFilter(openApiReq));

        assertTrue(openApiPrivateFilter.shouldNotFilter(healthReq));
        assertFalse(openApiPrivateFilter.shouldNotFilter(prometheusReq));
        assertFalse(openApiPrivateFilter.shouldNotFilter(openApiReq));
    }
}
