package com.themis.engine.api.common.dto;

import java.util.List;

/**
 * Standard paginated API response envelope.
 */
public record PagedResponse<T>(
    List<T> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    boolean hasNext
) {
    public PagedResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
