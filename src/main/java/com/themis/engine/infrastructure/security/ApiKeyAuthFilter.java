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
import java.util.Optional;

public class ApiKeyAuthFilter extends OncePerRequestFilter {
    private final ApiKeyRegistry apiKeyRegistry;
    private final ObjectMapper objectMapper;
    private final boolean openApiPublic;

    public ApiKeyAuthFilter(String expectedApiKey) {
        this(expectedApiKey, new ObjectMapper().findAndRegisterModules(), false);
    }

    public ApiKeyAuthFilter(String expectedApiKey, ObjectMapper objectMapper) {
        this(expectedApiKey, objectMapper, false);
    }

    public ApiKeyAuthFilter(String expectedApiKey, ObjectMapper objectMapper, boolean openApiPublic) {
        this(ApiKeyRegistry.fromConfiguration(expectedApiKey, null), objectMapper, openApiPublic);
    }

    public ApiKeyAuthFilter(ApiKeyRegistry apiKeyRegistry, ObjectMapper objectMapper, boolean openApiPublic) {
        if (apiKeyRegistry == null) {
            throw new IllegalArgumentException("ApiKeyRegistry cannot be null");
        }
        if (objectMapper == null) {
            throw new IllegalArgumentException("ObjectMapper cannot be null");
        }
        this.apiKeyRegistry = apiKeyRegistry;
        this.objectMapper = objectMapper;
        this.openApiPublic = openApiPublic;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return PublicEndpointMatcher.isPublicPath(request, openApiPublic);
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String requestKey = request.getHeader("X-API-KEY");

        if (requestKey == null) {
            writeErrorResponse(response, HttpStatus.UNAUTHORIZED, "Missing API Key", "Required header 'X-API-KEY' is missing.");
            return;
        }

        Optional<ApiKeyRegistry.AuthenticatedApiKey> matched = apiKeyRegistry.authenticate(requestKey);
        if (matched.isEmpty()) {
            writeErrorResponse(response, HttpStatus.UNAUTHORIZED, "Invalid API Key", "The provided 'X-API-KEY' is invalid.");
            return;
        }

        ApiKeyRegistry.AuthenticatedApiKey authenticatedKey = matched.get();
        ApiKeyAuthenticationToken auth = new ApiKeyAuthenticationToken(authenticatedKey.keyId(), authenticatedKey.scopes());
        SecurityContextHolder.getContext().setAuthentication(auth);

        filterChain.doFilter(request, response);
    }

    private void writeErrorResponse(HttpServletResponse response, HttpStatus status, String error, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        SecurityErrorBody body = SecurityErrorBody.of(status.value(), error, message);
        objectMapper.writeValue(response.getWriter(), body);
    }
}
