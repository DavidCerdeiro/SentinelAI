package com.sentinelai.security;

/**
 * Outcome of a rate-limit consumption attempt for a department.
 *
 * @param allowed           whether the request is permitted to proceed
 * @param remainingTokens   tokens left in the bucket after the attempt
 * @param retryAfterSeconds whole seconds to wait before retrying when rejected
 */
public record RateLimitResult(boolean allowed, long remainingTokens, long retryAfterSeconds) {
}
