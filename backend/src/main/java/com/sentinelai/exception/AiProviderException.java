package com.sentinelai.exception;

/**
 * Thrown when an external AI provider call fails.
 *
 * <p>The {@link #isTimeout()} flag distinguishes upstream timeouts (mapped to {@code 504} by the
 * global exception handler) from general provider failures (mapped to {@code 502}). When the
 * provider answered with an HTTP error status, {@link #getUpstreamStatusCode()} carries that
 * status; it is {@code null} for connection, timeout, and malformed-response failures.</p>
 *
 * <p><strong>Zero secret leakage (AGENTS.md):</strong> messages supplied by callers must never
 * contain API keys, {@code Authorization} headers, prompt text, or provider response bodies.</p>
 */
public class AiProviderException extends RuntimeException {

    private final boolean timeout;
    private final Integer upstreamStatusCode;

    /**
     * Creates a provider failure without an underlying cause.
     *
     * @param message            safe, credential-free and payload-free description
     * @param timeout            {@code true} when the provider call timed out
     * @param upstreamStatusCode HTTP status returned by the provider, or {@code null}
     */
    public AiProviderException(String message, boolean timeout, Integer upstreamStatusCode) {
        super(message);
        this.timeout = timeout;
        this.upstreamStatusCode = upstreamStatusCode;
    }

    /**
     * Creates a provider failure wrapping the original transport or parsing error.
     *
     * @param message            safe, credential-free and payload-free description
     * @param timeout            {@code true} when the provider call timed out
     * @param upstreamStatusCode HTTP status returned by the provider, or {@code null}
     * @param cause              original error, never exposed to API clients verbatim
     */
    public AiProviderException(String message,
                               boolean timeout,
                               Integer upstreamStatusCode,
                               Throwable cause) {
        super(message, cause);
        this.timeout = timeout;
        this.upstreamStatusCode = upstreamStatusCode;
    }

    public boolean isTimeout() {
        return timeout;
    }

    public Integer getUpstreamStatusCode() {
        return upstreamStatusCode;
    }
}
