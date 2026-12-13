package com.themis.engine.infrastructure.security;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

class ApiKeyRegistryTest {

    @Test
    void supportsPrimaryKeyPlusMultiplePlaintextAndSha256ScopedKeysForRotation() throws Exception {
        String rotatedSecret = "gameplay-rotated-secret-v2";
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(rotatedSecret.getBytes(StandardCharsets.UTF_8));
        String sha256Spec = "sha256:" + HexFormat.of().formatHex(digest);

        ApiKeyRegistry registry = ApiKeyRegistry.fromConfiguration(
            "primary-admin-key",
            "reader-1:read-only-secret:READ;gameplay-v2:" + sha256Spec + ":READ,WRITE;prom-1:prom-secret:METRICS"
        );

        assertEquals(4, registry.size());

        var primary = registry.authenticate("primary-admin-key").orElseThrow();
        assertEquals("default", primary.keyId());
        assertTrue(primary.scopes().contains(ApiKeyScope.READ));
        assertTrue(primary.scopes().contains(ApiKeyScope.WRITE));
        assertTrue(primary.scopes().contains(ApiKeyScope.METRICS));

        var reader = registry.authenticate("read-only-secret").orElseThrow();
        assertEquals("reader-1", reader.keyId());
        assertEquals(java.util.Set.of(ApiKeyScope.READ), reader.scopes());

        var gameplayV2 = registry.authenticate(rotatedSecret).orElseThrow();
        assertEquals("gameplay-v2", gameplayV2.keyId());
        assertEquals(java.util.Set.of(ApiKeyScope.READ, ApiKeyScope.WRITE), gameplayV2.scopes());

        var metrics = registry.authenticate("prom-secret").orElseThrow();
        assertEquals("prom-1", metrics.keyId());
        assertEquals(java.util.Set.of(ApiKeyScope.METRICS), metrics.scopes());

        assertTrue(registry.authenticate("unknown-key").isEmpty());
        assertTrue(registry.authenticate(" ").isEmpty());
        assertTrue(registry.authenticate(null).isEmpty());
    }

    @Test
    void rejectsEmptyOrMalformedApiKeyConfigurations() {
        assertThrows(IllegalStateException.class, () -> ApiKeyRegistry.fromConfiguration(null, null));
        assertThrows(IllegalStateException.class, () -> ApiKeyRegistry.fromConfiguration(" ", " "));
        assertThrows(IllegalStateException.class, () -> ApiKeyRegistry.fromConfiguration(null, "bad-format"));
        assertThrows(IllegalStateException.class, () -> ApiKeyRegistry.fromConfiguration(null, "k1:secret:UNKNOWN_SCOPE"));
        assertThrows(IllegalStateException.class, () -> ApiKeyRegistry.fromConfiguration(null, "k1:sha256:nothex:READ"));
        assertThrows(IllegalStateException.class, () -> ApiKeyRegistry.fromConfiguration("p1", "default:other:READ"));
        assertThrows(IllegalStateException.class, () -> ApiKeyRegistry.fromConfiguration(null, "dup:s1:READ;dup:s2:WRITE"));
    }
}
