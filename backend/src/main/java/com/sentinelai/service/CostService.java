package com.sentinelai.service;

import com.sentinelai.entity.AiModel;
import com.sentinelai.exception.ModelNotFoundException;
import com.sentinelai.repository.AiModelRepository;
import com.sentinelai.service.pii.MaskedPrompt;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Calculates exact token-based request costs and conservative pre-call budget
 * reservations from the {@code ai_models} catalogue.
 *
 * <p>Prices in {@code ai_models} are stored per 1,000,000 tokens, so costs are
 * computed as {@code (tokens * costPer1mTokens) / 1_000_000}. All monetary
 * arithmetic uses {@link BigDecimal} only and returns scale 6 with
 * {@link RoundingMode#HALF_UP}.</p>
 */
@Service
public class CostService {

    private static final int MONETARY_SCALE = 6;
    private static final BigDecimal TOKENS_PER_MILLION = new BigDecimal("1000000");
    private static final int DEFAULT_OUTPUT_TOKEN_ALLOWANCE = 512;
    private static final int CHARS_PER_ESTIMATED_TOKEN = 4;

    private final AiModelRepository aiModelRepository;

    public CostService(AiModelRepository aiModelRepository) {
        this.aiModelRepository = Objects.requireNonNull(
                aiModelRepository, "aiModelRepository must not be null");
    }

    /**
     * Resolves an active model by its public model code.
     *
     * @param modelIdentifier model code to look up
     * @return the active model
     * @throws IllegalArgumentException if the identifier is {@code null} or blank
     * @throws ModelNotFoundException   if no active model exists with that code
     */
    public AiModel resolveActiveModel(String modelIdentifier) {
        if (modelIdentifier == null || modelIdentifier.isBlank()) {
            throw new IllegalArgumentException("modelIdentifier must not be null or blank");
        }
        return aiModelRepository.findByModelCodeAndActiveTrue(modelIdentifier)
                .orElseThrow(() -> new ModelNotFoundException(modelIdentifier));
    }

    /**
     * Computes the exact cost for the given token usage using the model's
     * per-1M-token tariffs.
     *
     * @param model        model whose tariffs apply, never {@code null}
     * @param inputTokens  prompt token count, must be {@code >= 0}
     * @param outputTokens completion token count, must be {@code >= 0}
     * @return cost with scale 6 and {@link RoundingMode#HALF_UP}
     */
    public BigDecimal calculateExactCost(AiModel model, int inputTokens, int outputTokens) {
        Objects.requireNonNull(model, "model must not be null");
        if (inputTokens < 0) {
            throw new IllegalArgumentException("inputTokens must not be negative");
        }
        if (outputTokens < 0) {
            throw new IllegalArgumentException("outputTokens must not be negative");
        }
        BigDecimal inputCost = model.getInputCostPer1mTokens();
        BigDecimal outputCost = model.getOutputCostPer1mTokens();
        Objects.requireNonNull(inputCost, "inputCostPer1mTokens must not be null");
        Objects.requireNonNull(outputCost, "outputCostPer1mTokens must not be null");

        BigDecimal inputTotal = BigDecimal.valueOf(inputTokens).multiply(inputCost);
        BigDecimal outputTotal = BigDecimal.valueOf(outputTokens).multiply(outputCost);
        return inputTotal.add(outputTotal)
                .divide(TOKENS_PER_MILLION, MONETARY_SCALE, RoundingMode.HALF_UP);
    }

    /**
     * Computes a conservative pre-call budget reservation for a masked prompt.
     *
     * <p>Estimation heuristic: input tokens are estimated as
     * {@code max(1, ceil(maskedText.length() / 4))} (4 characters per token,
     * rounded up, minimum 1 token), and output tokens are assumed to be
     * {@value #DEFAULT_OUTPUT_TOKEN_ALLOWANCE}. The resulting estimates are
     * passed to {@link #calculateExactCost(AiModel, int, int)}. No prompt
     * text is logged.</p>
     *
     * @param model        model whose tariffs apply, never {@code null}
     * @param maskedPrompt PII-masked prompt, never {@code null}
     * @return conservative reservation cost with scale 6 and {@link RoundingMode#HALF_UP}
     */
    public BigDecimal estimateReservationCost(AiModel model, MaskedPrompt maskedPrompt) {
        Objects.requireNonNull(model, "model must not be null");
        Objects.requireNonNull(maskedPrompt, "maskedPrompt must not be null");

        int length = maskedPrompt.maskedText().length();
        int estimatedInputTokens = Math.max(
                1,
                (length + CHARS_PER_ESTIMATED_TOKEN - 1) / CHARS_PER_ESTIMATED_TOKEN
        );
        return calculateExactCost(model, estimatedInputTokens, DEFAULT_OUTPUT_TOKEN_ALLOWANCE);
    }
}
