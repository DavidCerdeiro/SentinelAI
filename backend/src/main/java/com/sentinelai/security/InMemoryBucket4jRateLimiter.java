package com.sentinelai.security;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory Bucket4j-backed rate limiter keyed by department.
 *
 * <p>Each department owns a token bucket sized to its current requests-per-minute limit.
 * When the configured limit changes, the bucket is replaced atomically.</p>
 */
@Service
public class InMemoryBucket4jRateLimiter implements RateLimiterService {

    private final ConcurrentHashMap<UUID, BucketEntry> buckets = new ConcurrentHashMap<>();

    @Override
    public RateLimitResult tryConsume(UUID departmentId, int rpmLimit) {
        Bucket bucket = buckets.compute(departmentId, (id, existing) -> {
            if (existing != null && existing.rpmLimit() == rpmLimit) {
                return existing;
            }
            return new BucketEntry(rpmLimit, createBucket(rpmLimit));
        }).bucket();

        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            return new RateLimitResult(true, probe.getRemainingTokens(), 0L);
        }

        long retryAfterSeconds = Math.max(
                1L,
                (probe.getNanosToWaitForRefill() + 999_999_999L) / 1_000_000_000L
        );
        return new RateLimitResult(false, 0L, retryAfterSeconds);
    }

    @Override
    public void reset() {
        buckets.clear();
    }

    private static Bucket createBucket(int rpmLimit) {
        Bandwidth limit = Bandwidth.builder()
                .capacity(rpmLimit)
                .refillGreedy(rpmLimit, Duration.ofMinutes(1))
                .build();
        return Bucket.builder()
                .addLimit(limit)
                .build();
    }

    private record BucketEntry(int rpmLimit, Bucket bucket) {
    }
}
