package com.themis.engine.api.common.error;

import com.themis.engine.IntegrationTest;
import com.themis.engine.infrastructure.security.CorrelationIdFilter;
import com.themis.engine.infrastructure.security.RateLimitFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
class SecurityAndRateLimitTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void testGetActuatorHealth_WithoutApiKey_Succeeds() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void testGetActuatorPrometheus_RequiresApiKey() throws Exception {
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Missing API Key"))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.details").isArray())
                .andExpect(jsonPath("$.fieldErrors").isMap());

        mockMvc.perform(get("/actuator/prometheus")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isOk());
    }

    @Test
    void testGetCharacters_WithoutApiKey_Fails401() throws Exception {
        mockMvc.perform(get("/api/characters/some-id"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Missing API Key"))
                .andExpect(jsonPath("$.message").value("Required header 'X-API-KEY' is missing."))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.details").isArray())
                .andExpect(jsonPath("$.fieldErrors").isMap());
    }

    @Test
    void testGetCharacters_WithInvalidApiKey_Fails401() throws Exception {
        mockMvc.perform(get("/api/characters/some-id")
                .header("X-API-KEY", "wrong-key"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Invalid API Key"))
                .andExpect(jsonPath("$.message").value("The provided 'X-API-KEY' is invalid."))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void testRateLimit_Exceeded_Returns429WithStandardHeaders() throws Exception {
        String testIp = "192.168.1.100";
        for (int i = 0; i < 100; i++) {
            mockMvc.perform(get("/api/characters/some-id")
                    .header("X-API-KEY", "default-dev-key")
                    .header("X-Forwarded-For", testIp))
                    .andExpect(status().isNotFound())
                    .andExpect(header().exists(RateLimitFilter.HEADER_RATE_LIMIT_REMAINING));
        }

        // 101st request from same IP should get 429 with Retry-After and canonical ErrorResponse shape
        mockMvc.perform(get("/api/characters/some-id")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", testIp))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(RateLimitFilter.HEADER_RATE_LIMIT_REMAINING, "0"))
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.error").value("Too Many Requests"))
                .andExpect(jsonPath("$.message").value("Rate limit exceeded. Maximum 100 requests per minute allowed."))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.details").isArray())
                .andExpect(jsonPath("$.fieldErrors").isMap());
    }

    @Test
    void testRateLimit_ClientPrependedXForwardedForCannotBypassLimit() throws Exception {
        // Real client IP appended by the trusted proxy is the rightmost entry (198.51.100.77).
        // Rotating a spoofed leftmost entry must still hit the same bucket.
        String proxyObservedClientIp = "198.51.100.77";
        for (int i = 0; i < 100; i++) {
            String spoofedLeft = "10.0." + (i / 255) + "." + (i % 255);
            mockMvc.perform(get("/api/characters/some-id")
                    .header("X-API-KEY", "default-dev-key")
                    .header("X-Forwarded-For", spoofedLeft + ", " + proxyObservedClientIp))
                    .andExpect(status().isNotFound());
        }

        mockMvc.perform(get("/api/characters/some-id")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "203.0.113.99, " + proxyObservedClientIp))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void testOpenApiSpecExposesDocumentedEndpointsAndApiKeyScheme() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").exists())
                .andExpect(jsonPath("$.info.title").value("Themis Engine API"))
                .andExpect(jsonPath("$.components.securitySchemes.ApiKeyAuth.name").value("X-API-KEY"))
                .andExpect(jsonPath("$.paths['/api/characters']").exists())
                .andExpect(jsonPath("$.paths['/api/combat/attack']").exists())
                .andExpect(jsonPath("$.paths['/api/encounters']").exists());
    }

    @Test
    void testActuatorPrometheusEnforcesRateLimitWhileHealthAndPublicOpenApiRemainExempt() throws Exception {
        String attackerIp = "198.51.100.88";

        // 100 failed API-key brute-force attempts against /actuator/prometheus consume the IP bucket
        for (int i = 0; i < 100; i++) {
            mockMvc.perform(get("/actuator/prometheus")
                    .header("X-API-KEY", "wrong-key-" + i)
                    .header("X-Forwarded-For", attackerIp))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string(RateLimitFilter.HEADER_RATE_LIMIT_REMAINING, String.valueOf(99 - i)));
        }

        // 101st attempt is throttled with 429 Too Many Requests before reaching authentication
        mockMvc.perform(get("/actuator/prometheus")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", attackerIp))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(RateLimitFilter.HEADER_RATE_LIMIT_REMAINING, "0"))
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));

        // Public health and OpenAPI endpoints remain accessible without burning or checking the rate-limit bucket
        mockMvc.perform(get("/actuator/health")
                .header("X-Forwarded-For", attackerIp))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(RateLimitFilter.HEADER_RATE_LIMIT_REMAINING));

        mockMvc.perform(get("/v3/api-docs")
                .header("X-Forwarded-For", attackerIp))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(RateLimitFilter.HEADER_RATE_LIMIT_REMAINING));
    }

    @Test
    void testCorrelationIdFilterGeneratesEchoesAndSanitizesHeaderAcrossResponses() throws Exception {
        // 1. Missing X-Correlation-Id generates a UUID and echoes it even on 401 responses
        mockMvc.perform(get("/api/characters/some-id"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists(CorrelationIdFilter.HEADER_CORRELATION_ID));

        // 2. Valid client-provided X-Correlation-Id is echoed verbatim
        mockMvc.perform(get("/actuator/health")
                .header(CorrelationIdFilter.HEADER_CORRELATION_ID, "req-abc_123.45"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdFilter.HEADER_CORRELATION_ID, "req-abc_123.45"));

        // 3. Unsafe / malformed X-Correlation-Id is replaced with a generated UUID
        String invalidHeader = "bad id with spaces";
        mockMvc.perform(get("/actuator/health")
                .header(CorrelationIdFilter.HEADER_CORRELATION_ID, invalidHeader))
                .andExpect(status().isOk())
                .andExpect(header().exists(CorrelationIdFilter.HEADER_CORRELATION_ID))
                .andExpect(header().string(CorrelationIdFilter.HEADER_CORRELATION_ID, org.hamcrest.Matchers.not(invalidHeader)));
    }
}
