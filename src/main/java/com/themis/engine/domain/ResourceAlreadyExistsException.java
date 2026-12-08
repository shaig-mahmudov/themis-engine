package com.themis.engine.domain;

/**
 * Domain exception thrown when attempting to create an aggregate or resource with an ID that already exists.
 */
public class ResourceAlreadyExistsException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public ResourceAlreadyExistsException(String message) {
        super(message);
    }

    public ResourceAlreadyExistsException(String resourceType, String resourceId) {
        super(resourceType + " already exists: " + resourceId);
    }
}
