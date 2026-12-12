package com.themis.engine.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

public class RateLimitFilter extends OncePerRequestFilter {

    public static final String HEADER_RATE_LIMIT_REMAINING = "X-RateLimit-Remaining";

    private final RateLimitBackend rateLimitBackend;
    private final boolean trustForwardedHeaders;
    private final int trustedProxyHops;
    private final ObjectMapper objectMapper;
    private final boolean openApiPublic;
    private final int capacity;
    private final Duration refillPeriod;

    public RateLimitFilter(boolean trustForwardedHeaders, int maxClients) {
        this(
            new InMemoryRateLimitBackend(maxClients),
            trustForwardedHeaders,
            1,
            new ObjectMapper().findAndRegisterModules(),
            false,
            InMemoryRateLimitBackend.DEFAULT_CAPACITY,
            InMemoryRateLimitBackend.DEFAULT_REFILL_PERIOD
        );
    }

    public RateLimitFilter(
        RateLimitBackend rateLimitBackend,
        boolean trustForwardedHeaders,
        int trustedProxyHops,
        ObjectMapper objectMapper
    ) {
        this(
            rateLimitBackend,
            trustForwardedHeaders,
            trustedProxyHops,
            objectMapper,
            false,
            InMemoryRateLimitBackend.DEFAULT_CAPACITY,
            InMemoryRateLimitBackend.DEFAULT_REFILL_PERIOD
        );
    }

    public RateLimitFilter(
        RateLimitBackend rateLimitBackend,
        boolean trustForwardedHeaders,
        int trustedProxyHops,
        ObjectMapper objectMapper,
        boolean openApiPublic,
        int capacity,
        Duration refillPeriod
    ) {
        if (rateLimitBackend == null) {
            throw new IllegalArgumentException("RateLimitBackend cannot be null");
        }
        if (trustedProxyHops < 1) {
            throw new IllegalArgumentException("Trusted proxy hops must be at least 1");
        }
        if (objectMapper == null) {
            throw new IllegalArgumentException("ObjectMapper cannot be null");
        }
        if (capacity < 1) {
            throw new IllegalArgumentException("Rate-limit capacity must be at least 1");
        }
        if (refillPeriod == null || refillPeriod.isNegative() || refillPeriod.isZero()) {
            throw new IllegalArgumentException("Rate-limit refill period must be positive");
        }
        this.rateLimitBackend = rateLimitBackend;
        this.trustForwardedHeaders = trustForwardedHeaders;
        this.trustedProxyHops = trustedProxyHops;
        this.objectMapper = objectMapper;
        this.openApiPublic = openApiPublic;
        this.capacity = capacity;
        this.refillPeriod = refillPeriod;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return PublicEndpointMatcher.isPublicPath(request, openApiPublic);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String ip = getClientIp(request);
        RateLimitDecision decision = rateLimitBackend.tryConsume(ip);
        response.setHeader(HEADER_RATE_LIMIT_REMAINING, String.valueOf(decision.remainingTokens()));

        if (decision.allowed()) {
            filterChain.doFilter(request, response);
        } else {
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(decision.retryAfterSeconds()));
            String windowText = Duration.ofMinutes(1).equals(refillPeriod)
                ? "minute"
                : refillPeriod.toSeconds() + " seconds";
            writeErrorResponse(
                response,
                HttpStatus.TOO_MANY_REQUESTS,
                "Too Many Requests",
                "Rate limit exceeded. Maximum " + capacity + " requests per " + windowText + " allowed."
            );
        }
    }

    String getClientIp(HttpServletRequest request) {
        if (!trustForwardedHeaders) {
            return request.getRemoteAddr();
        }

        String xfHeader = request.getHeader("X-Forwarded-For");
        if (xfHeader == null || xfHeader.isBlank()) {
            return request.getRemoteAddr();
        }

        List<String> hops = new ArrayList<>();
        for (String part : xfHeader.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                hops.add(trimmed);
            }
        }
        if (hops.isEmpty()) {
            return request.getRemoteAddr();
        }

        // Select the client IP appended by the outermost trusted reverse proxy (counted from the right)
        // so client-prepended X-Forwarded-For entries cannot spoof the rate-limit key.
        int index = Math.max(0, hops.size() - trustedProxyHops);
        return hops.get(index);
    }

    private void writeErrorResponse(HttpServletResponse response, HttpStatus status, String error, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        SecurityErrorBody body = SecurityErrorBody.of(status.value(), error, message);
        objectMapper.writeValue(response.getWriter(), body);
    }
}
