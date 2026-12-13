package com.themis.engine.infrastructure.security;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public class ApiKeyAuthenticationToken extends AbstractAuthenticationToken {
    private final String keyId;

    public ApiKeyAuthenticationToken(String keyId) {
        super(List.of());
        this.keyId = keyId;
        setAuthenticated(false);
    }

    public ApiKeyAuthenticationToken(String keyId, boolean authenticated) {
        this(keyId, authenticated ? EnumSet.allOf(ApiKeyScope.class) : Set.of(), authenticated);
    }

    public ApiKeyAuthenticationToken(String keyId, Set<ApiKeyScope> scopes) {
        this(keyId, scopes, true);
    }

    private ApiKeyAuthenticationToken(String keyId, Set<ApiKeyScope> scopes, boolean authenticated) {
        super(toAuthorities(scopes, authenticated));
        this.keyId = keyId;
        setAuthenticated(authenticated);
    }

    private static List<GrantedAuthority> toAuthorities(Set<ApiKeyScope> scopes, boolean authenticated) {
        if (!authenticated) {
            return List.of();
        }
        List<GrantedAuthority> authorities = new ArrayList<>();
        authorities.add(new SimpleGrantedAuthority("ROLE_API_USER"));
        if (scopes != null) {
            for (ApiKeyScope scope : scopes) {
                authorities.add(new SimpleGrantedAuthority(scope.authority()));
            }
        }
        return List.copyOf(authorities);
    }

    @Override
    public Object getCredentials() {
        return null;
    }

    @Override
    public Object getPrincipal() {
        return keyId;
    }
}
