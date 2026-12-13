package com.themis.engine.domain;

import java.util.List;

/**
 * Framework-independent page slice returned by outbound repository ports and query services.
 */
public record PageResult<T>(
    List<T> items,
    int page,
    int size,
    long totalElements,
    int totalPages
) {
    public PageResult {
        if (page < 0) {
            throw new IllegalArgumentException("Page index cannot be negative");
        }
        if (size < 1) {
            throw new IllegalArgumentException("Page size must be at least 1");
        }
        if (totalElements < 0) {
            throw new IllegalArgumentException("Total elements cannot be negative");
        }
        if (totalPages < 0) {
            throw new IllegalArgumentException("Total pages cannot be negative");
        }
        items = items == null ? List.of() : List.copyOf(items);
    }
}
