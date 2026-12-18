package com.sentinelai.exception;

import java.util.Objects;

/**
 * Thrown when a requested AI model identifier is unknown or the model is disabled.
 *
 * <p>Carries only the public model identifier supplied by the caller; never includes
 * prompt text, credentials, or database internals.</p>
 */
public class ModelNotFoundException extends RuntimeException {

    private final String modelIdentifier;

    public ModelNotFoundException(String modelIdentifier) {
        super("AI model not found or inactive: "
                + Objects.requireNonNull(modelIdentifier, "modelIdentifier must not be null"));
        this.modelIdentifier = modelIdentifier;
    }

    public String getModelIdentifier() {
        return modelIdentifier;
    }
}
