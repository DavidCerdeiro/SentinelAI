package com.sentinelai.dto;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * Result of a proxied AI completion.
 *
 * <p>{@link #maskedPrompt()} is the prompt after {@code PiiMaskingService} processing, never the raw
 * user input, so this payload can be returned safely without leaking PII. {@link #cost()} uses
 * {@link BigDecimal} with scale 6 ({@code RoundingMode.HALF_UP}).</p>
 *
 * @param receiptId               identifier of the persisted usage receipt
 * @param model                   model code that served the request
 * @param answer                  completion text returned by the provider
 * @param maskedPrompt            PII-masked prompt that was sent to the provider
 * @param redactedEntitiesSummary redacted occurrence counts per PII category
 * @param inputTokens             provider-reported prompt token count
 * @param outputTokens            provider-reported completion token count
 * @param cost                    exact billed cost for this request (scale 6)
 * @param quota                   monthly quota snapshot after settlement
 */
public record GatewayResponse(
        UUID receiptId,
        String model,
        String answer,
        String maskedPrompt,
        Map<String, Integer> redactedEntitiesSummary,
        int inputTokens,
        int outputTokens,
        BigDecimal cost,
        QuotaMetadata quota
) {
}
