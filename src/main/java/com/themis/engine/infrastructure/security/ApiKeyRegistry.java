package com.themis.engine.infrastructure.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Stores configured API key SHA-256 digests and scopes without retaining plaintext secrets in memory.
 * Supports both the legacy single {@code THEMIS_API_KEY} and multi-key rotation via {@code THEMIS_API_KEYS}.
 */
public final class ApiKeyRegistry {

    private static final Pattern SAFE_KEY_ID = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");
    private static final Pattern HEX_SHA256 = Pattern.compile("^[0-9a-fA-F]{64}$");
    private static final HexFormat HEX = HexFormat.of();

    private final List<Entry> entries;

    private ApiKeyRegistry(List<Entry> entries) {
        this.entries = List.copyOf(entries);
    }

    public static ApiKeyRegistry fromConfiguration(String primaryApiKey, String additionalApiKeysSpec) {
        List<Entry> parsed = new ArrayList<>();
        Set<String> seenKeyIds = new HashSet<>();

        if (primaryApiKey != null && !primaryApiKey.isBlank()) {
            String trimmed = primaryApiKey.trim();
            seenKeyIds.add("default");
            parsed.add(new Entry("default", sha256(trimmed), EnumSet.allOf(ApiKeyScope.class)));
        }

        if (additionalApiKeysSpec != null && !additionalApiKeysSpec.isBlank()) {
            for (String rawSegment : additionalApiKeysSpec.split(";")) {
                String segment = rawSegment.trim();
                if (segment.isEmpty()) {
                    continue;
                }
                Entry entry = parseEntry(segment);
                if (!seenKeyIds.add(entry.keyId())) {
                    throw new IllegalStateException("Duplicate API key id in THEMIS_API_KEYS: " + entry.keyId());
                }
                parsed.add(entry);
            }
        }

        if (parsed.isEmpty()) {
            throw new IllegalStateException("At least one API key must be configured via THEMIS_API_KEY or THEMIS_API_KEYS");
        }

        return new ApiKeyRegistry(parsed);
    }

    public Optional<AuthenticatedApiKey> authenticate(String presentedSecret) {
        if (presentedSecret == null || presentedSecret.isBlank()) {
            return Optional.empty();
        }
        byte[] presentedDigest = sha256(presentedSecret);
        AuthenticatedApiKey matched = null;
        // Iterate all entries without short-circuiting so key count/position is not leaked via timing.
        for (Entry entry : entries) {
            if (MessageDigest.isEqual(entry.sha256Digest(), presentedDigest)) {
                matched = new AuthenticatedApiKey(entry.keyId(), entry.scopes());
            }
        }
        return Optional.ofNullable(matched);
    }

    public int size() {
        return entries.size();
    }

    private static Entry parseEntry(String segment) {
        int firstColon = segment.indexOf(':');
        int lastColon = segment.lastIndexOf(':');
        if (firstColon <= 0 || lastColon <= firstColon) {
            throw new IllegalStateException("Malformed THEMIS_API_KEYS entry (expected <keyId>:<secretOrSha256>:<scopes>)");
        }

        String keyId = segment.substring(0, firstColon).trim();
        String secretSpec = segment.substring(firstColon + 1, lastColon).trim();
        String scopesSpec = segment.substring(lastColon + 1).trim();

        if (!SAFE_KEY_ID.matcher(keyId).matches()) {
            throw new IllegalStateException("Invalid API key id in THEMIS_API_KEYS: " + keyId);
        }
        if (secretSpec.isBlank()) {
            throw new IllegalStateException("API key secret cannot be blank for keyId: " + keyId);
        }

        byte[] digest;
        if (secretSpec.regionMatches(true, 0, "sha256:", 0, 7)) {
            String hex = secretSpec.substring(7).trim();
            if (!HEX_SHA256.matcher(hex).matches()) {
                throw new IllegalStateException("Invalid sha256 hex digest for keyId: " + keyId);
            }
            digest = HEX.parseHex(hex);
        } else {
            digest = sha256(secretSpec);
        }

        EnumSet<ApiKeyScope> scopes = EnumSet.noneOf(ApiKeyScope.class);
        for (String token : scopesSpec.split(",")) {
            String trimmedToken = token.trim();
            if (trimmedToken.isEmpty()) {
                continue;
            }
            try {
                scopes.add(ApiKeyScope.valueOf(trimmedToken.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException("Unknown API key scope '" + trimmedToken + "' for keyId: " + keyId, ex);
            }
        }
        if (scopes.isEmpty()) {
            throw new IllegalStateException("At least one scope must be specified for keyId: " + keyId);
        }

        return new Entry(keyId, digest, Collections.unmodifiableSet(scopes));
    }

    private static byte[] sha256(String secret) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    public record AuthenticatedApiKey(String keyId, Set<ApiKeyScope> scopes) {}

    private record Entry(String keyId, byte[] sha256Digest, Set<ApiKeyScope> scopes) {}
}
