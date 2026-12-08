package com.themis.engine.domain;

/**
 * Domain exception thrown when an expected aggregate version precondition
 * (such as an HTTP {@code If-Match} ETag) does not match the current stored version.
 */
public class PreconditionFailedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public PreconditionFailedException(String message) {
        super(message);
    }

    public PreconditionFailedException(Long expectedVersion, Long actualVersion) {
        super("Expected version " + expectedVersion + " does not match current version " + actualVersion);
    }
}
