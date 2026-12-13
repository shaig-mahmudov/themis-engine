package com.themis.engine.infrastructure.security;

/**
 * Authorization scopes granted to authenticated API keys.
 */
public enum ApiKeyScope {
    READ("ROLE_API_READ"),
    WRITE("ROLE_API_WRITE"),
    METRICS("ROLE_METRICS");

    private final String authority;

    ApiKeyScope(String authority) {
        this.authority = authority;
    }

    public String authority() {
        return authority;
    }
}
