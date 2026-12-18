package com.sentinelai.client;

import com.sentinelai.entity.AiModel;
import com.sentinelai.service.pii.MaskedPrompt;

/**
 * Outbound port for AI provider completions.
 *
 * <p><strong>Compile-time PII boundary (AGENTS.md):</strong> implementations receive a
 * {@link MaskedPrompt} produced by {@code PiiMaskingService} and never a raw {@code String}
 * prompt, so an unmasked prompt cannot reach an external provider through this abstraction.</p>
 */
public interface AiClient {

    /**
     * Requests a single chat completion for an already-masked prompt.
     *
     * @param maskedPrompt prompt previously processed by {@code PiiMaskingService}, never
     *                     {@code null}
     * @param model        model that must serve the request, never {@code null}
     * @return the completion content together with the provider-reported token usage
     */
    AiCompletionResult complete(MaskedPrompt maskedPrompt, AiModel model);
}
