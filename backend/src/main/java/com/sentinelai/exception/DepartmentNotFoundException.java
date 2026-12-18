package com.sentinelai.exception;

import java.util.Objects;
import java.util.UUID;

/**
 * Thrown when a requested department identifier does not exist in the database.
 */
public class DepartmentNotFoundException extends RuntimeException {

    private final UUID departmentId;

    public DepartmentNotFoundException(UUID departmentId) {
        super("Department not found: " + Objects.requireNonNull(departmentId, "departmentId must not be null"));
        this.departmentId = departmentId;
    }

    public UUID getDepartmentId() {
        return departmentId;
    }
}
