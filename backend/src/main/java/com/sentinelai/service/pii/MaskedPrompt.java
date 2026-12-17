package com.sentinelai.service.pii;

import java.util.Map;
import java.util.Objects;

/**
 * Immutable Value Object representing a prompt that has already been processed by
 * {@link PiiMaskingService}.
 *
 * <p><strong>Compile-time PII boundary (AGENTS.md):</strong> this class is {@code final} and
 * intentionally exposes only a package-private constructor so that only {@link PiiMaskingService}
 * (in {@code com.sentinelai.service.pii}) can instantiate it. Callers such as
 * {@code UsageReceipt.create(...)} and external AI clients accept {@code MaskedPrompt} rather than
 * raw {@code String} prompts, making it impossible to bypass PII masking at compile time.</p>
 *
 * <p>{@link #toString()} intentionally omits {@link #maskedText()} and outputs metadata only so
 * prompt contents cannot leak into logs or exception messages.</p>
 */
public final class MaskedPrompt {

    private final String maskedText;
    private final Map<String, Integer> redactedEntitiesSummary;

    /**
     * Package-private constructor: only {@link PiiMaskingService} may create instances.
     *
     * @param maskedText              sanitized prompt text, never {@code null}
     * @param redactedEntitiesSummary redacted occurrence counts per PII category
     *                                ({@code "DNI"}, {@code "IBAN"}, {@code "EMAIL"}, {@code "PHONE"}),
     *                                never {@code null}; copied defensively into an unmodifiable map
     */
    MaskedPrompt(String maskedText, Map<String, Integer> redactedEntitiesSummary) {
        this.maskedText = Objects.requireNonNull(maskedText, "maskedText must not be null");
        Objects.requireNonNull(redactedEntitiesSummary, "redactedEntitiesSummary must not be null");
        Map<String, Integer> immutableCopy = Map.copyOf(redactedEntitiesSummary);
        for (Map.Entry<String, Integer> entry : immutableCopy.entrySet()) {
            if (entry.getValue() <= 0) {
                throw new IllegalArgumentException(
                        "Redacted entity count must be positive for type: " + entry.getKey());
            }
        }
        this.redactedEntitiesSummary = immutableCopy;
    }

    /**
     * Returns the prompt text with all detected PII replaced by deterministic placeholders.
     */
    public String maskedText() {
        return maskedText;
    }

    /**
     * Returns an unmodifiable map of total redacted occurrences per PII category
     * (keys drawn from {@code "IBAN"}, {@code "EMAIL"}, {@code "DNI"}, {@code "PHONE"};
     * zero-count categories are omitted).
     */
    public Map<String, Integer> redactedEntitiesSummary() {
        return redactedEntitiesSummary;
    }

    /**
     * Returns {@code true} if at least one PII entity was redacted from the prompt.
     */
    public boolean hasRedactions() {
        return !redactedEntitiesSummary.isEmpty();
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof MaskedPrompt that)) {
            return false;
        }
        return maskedText.equals(that.maskedText)
                && redactedEntitiesSummary.equals(that.redactedEntitiesSummary);
    }

    @Override
    public int hashCode() {
        return Objects.hash(maskedText, redactedEntitiesSummary);
    }

    /**
     * Formats metadata only (text length, redaction flag, and category counts); never includes
     * prompt text.
     */
    @Override
    public String toString() {
        return "MaskedPrompt{length=" + maskedText.length()
                + ", hasRedactions=" + hasRedactions()
                + ", redactedEntitiesSummary=" + redactedEntitiesSummary
                + '}';
    }
}
