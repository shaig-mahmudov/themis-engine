package com.themis.engine.infrastructure.security;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Infrastructure-local error payload matching the API ErrorResponse JSON contract
 * without introducing a dependency from infrastructure onto the api package.
 */
record SecurityErrorBody(
    LocalDateTime timestamp,
    int status,
    String error,
    String message,
    List<String> details,
    Map<String, String> fieldErrors
) {
    static SecurityErrorBody of(int status, String error, String message) {
        return new SecurityErrorBody(LocalDateTime.now(), status, error, message, List.of(), Map.of());
    }
}
