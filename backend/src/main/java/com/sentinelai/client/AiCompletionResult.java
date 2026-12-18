package com.sentinelai.client;

/**
 * Immutable result of an {@link AiClient} completion.
 *
 * <p>Token counts are the provider-reported values used for exact cost accounting; they are
 * never negative.</p>
 *
 * @param content      completion text, never {@code null}
 * @param inputTokens  prompt token count, must be {@code >= 0}
 * @param outputTokens completion token count, must be {@code >= 0}
 */
public record AiCompletionResult(String content, int inputTokens, int outputTokens) {

    public AiCompletionResult {
        if (content == null) {
            throw new IllegalArgumentException("content must not be null");
        }
        if (inputTokens < 0) {
            throw new IllegalArgumentException("inputTokens must not be negative");
        }
        if (outputTokens < 0) {
            throw new IllegalArgumentException("outputTokens must not be negative");
        }
    }
}
