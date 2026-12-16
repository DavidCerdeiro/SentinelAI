package com.sentinelai.security;

import java.util.UUID;

/**
 * Authentication principal for a request authenticated with a department API key.
 *
 * <p>Contains only non-sensitive identifiers and rate-limit metadata. The raw API key
 * and its hash are never carried in the security context.</p>
 *
 * @param departmentId   owning department identifier
 * @param apiKeyId       identifier of the API key used for authentication
 * @param departmentName display name of the owning department
 * @param rpmLimit       requests-per-minute limit configured for the department
 */
public record AuthenticatedDepartment(UUID departmentId,
                                      UUID apiKeyId,
                                      String departmentName,
                                      int rpmLimit) {
}
