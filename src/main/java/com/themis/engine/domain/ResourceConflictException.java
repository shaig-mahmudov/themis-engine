package com.themis.engine.domain;

/**
 * Domain exception thrown when an operation conflicts with the current state
 * of related aggregates or resources (mapped to HTTP 409 Conflict).
 */
public class ResourceConflictException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public ResourceConflictException(String message) {
        super(message);
    }
}
