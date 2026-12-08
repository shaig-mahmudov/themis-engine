package com.themis.engine.api.common.error;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Structured error response returned by the API when operations fail.
 */
public record ErrorResponse(
    LocalDateTime timestamp,
    int status,
    String error,
    String message,
    List<String> details,
    Map<String, String> fieldErrors
) {
    public ErrorResponse {
        details = details != null ? List.copyOf(details) : List.of();
        fieldErrors = fieldErrors != null
            ? Collections.unmodifiableMap(new LinkedHashMap<>(fieldErrors))
            : Map.of();
    }

    public ErrorResponse(
        LocalDateTime timestamp,
        int status,
        String error,
        String message,
        List<String> details
    ) {
        this(timestamp, status, error, message, details, Map.of());
    }
}
