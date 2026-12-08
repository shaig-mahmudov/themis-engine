package com.themis.engine.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public class ApiKeyAuthFilter extends OncePerRequestFilter {
    private final String expectedApiKey;
    private final ObjectMapper objectMapper;

    public ApiKeyAuthFilter(String expectedApiKey) {
        this(expectedApiKey, new ObjectMapper().findAndRegisterModules());
    }

    public ApiKeyAuthFilter(String expectedApiKey, ObjectMapper objectMapper) {
        if (expectedApiKey == null || expectedApiKey.isBlank()) {
            throw new IllegalStateException("THEMIS_API_KEY must be configured");
        }
        if (objectMapper == null) {
            throw new IllegalArgumentException("ObjectMapper cannot be null");
        }
        this.expectedApiKey = expectedApiKey;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = normalizedPath(request);
        return path.equals("/actuator/health")
            || path.startsWith("/actuator/health/")
            || path.equals("/error");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String requestKey = request.getHeader("X-API-KEY");

        if (requestKey == null) {
            writeErrorResponse(response, HttpStatus.UNAUTHORIZED, "Missing API Key", "Required header 'X-API-KEY' is missing.");
            return;
        }

        if (!secureEquals(expectedApiKey, requestKey)) {
            writeErrorResponse(response, HttpStatus.UNAUTHORIZED, "Invalid API Key", "The provided 'X-API-KEY' is invalid.");
            return;
        }

        ApiKeyAuthenticationToken auth = new ApiKeyAuthenticationToken(requestKey, true);
        SecurityContextHolder.getContext().setAuthentication(auth);

        filterChain.doFilter(request, response);
    }

    private static String normalizedPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }

    private boolean secureEquals(String expected, String actual) {
        return MessageDigest.isEqual(
            expected.getBytes(StandardCharsets.UTF_8),
            actual.getBytes(StandardCharsets.UTF_8)
        );
    }

    private void writeErrorResponse(HttpServletResponse response, HttpStatus status, String error, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        SecurityErrorBody body = SecurityErrorBody.of(status.value(), error, message);
        objectMapper.writeValue(response.getWriter(), body);
    }
}
