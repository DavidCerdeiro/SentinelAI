package com.sentinelai.security;

import java.util.UUID;

/**
 * Per-department request rate limiter.
 */
public interface RateLimiterService {

    /**
     * Attempts to consume one request token for the given department.
     *
     * @param departmentId owning department identifier
     * @param rpmLimit     requests-per-minute limit for the department
     * @return the consumption outcome including remaining tokens or retry delay
     */
    RateLimitResult tryConsume(UUID departmentId, int rpmLimit);

    /**
     * Clears all in-memory rate-limit state.
     */
    void reset();
}
