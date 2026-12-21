package com.sentinelai.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Inbound request body for {@code POST /api/v1/proxy/completions}.
 *
 * <p><strong>Zero PII leakage (AGENTS.md):</strong> {@link #toString()} intentionally omits
 * {@link #prompt()} and reports only its length, so a raw prompt can never reach logs, exception
 * messages, or diagnostics through this record.</p>
 *
 * @param model  public model code to use, at most 100 characters
 * @param prompt raw user prompt; masked by {@code PiiMaskingService} before it leaves the process
 */
public record GatewayRequest(
        @NotBlank @Size(max = 100) String model,
        @NotBlank @Size(max = 32000) String prompt) {

    /**
     * Formats metadata only (model code and prompt length); never includes prompt text.
     */
    @Override
    public String toString() {
        return "GatewayRequest{model='" + model + '\''
                + ", promptLength=" + (prompt == null ? "null" : prompt.length())
                + '}';
    }
}
