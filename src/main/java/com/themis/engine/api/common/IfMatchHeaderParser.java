package com.themis.engine.api.common;

/**
 * Parses HTTP {@code If-Match} ETag headers into numeric aggregate version tokens.
 */
public final class IfMatchHeaderParser {

    private IfMatchHeaderParser() {
    }

    /**
     * Parses an {@code If-Match} header value (e.g., {@code "2"}, {@code W/"2"}, or {@code *}).
     *
     * @return the expected version number, or {@code null} if no version precondition was specified
     * @throws IllegalArgumentException if the header value is malformed
     */
    public static Long parseExpectedVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            return null;
        }
        String candidate = ifMatch.trim();
        if ("*".equals(candidate)) {
            return null;
        }
        if (candidate.startsWith("W/") || candidate.startsWith("w/")) {
            candidate = candidate.substring(2).trim();
        }
        if (candidate.startsWith("\"") && candidate.endsWith("\"") && candidate.length() >= 2) {
            candidate = candidate.substring(1, candidate.length() - 1).trim();
        }
        try {
            long version = Long.parseLong(candidate);
            if (version < 0) {
                throw new IllegalArgumentException("Invalid If-Match ETag header: version cannot be negative");
            }
            return version;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid If-Match ETag header: " + ifMatch);
        }
    }
}
