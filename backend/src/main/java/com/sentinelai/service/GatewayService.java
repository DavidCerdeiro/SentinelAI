package com.sentinelai.service;

import com.sentinelai.client.AiClient;
import com.sentinelai.client.AiCompletionResult;
import com.sentinelai.dto.GatewayRequest;
import com.sentinelai.dto.GatewayResponse;
import com.sentinelai.dto.QuotaMetadata;
import com.sentinelai.entity.AiModel;
import com.sentinelai.security.AuthenticatedDepartment;
import com.sentinelai.service.budget.BudgetReservation;
import com.sentinelai.service.budget.BudgetService;
import com.sentinelai.service.budget.BudgetSettlementResult;
import com.sentinelai.service.pii.MaskedPrompt;
import com.sentinelai.service.pii.PiiMaskingService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Orchestrates the end-to-end AI proxy pipeline: model resolution, PII masking, budget reservation,
 * provider call, exact cost reconciliation, and usage receipt persistence.
 *
 * <h2>Transaction design</h2>
 * <p><strong>This service is deliberately not {@code @Transactional}.</strong> Database
 * transactions stay confined to the short {@link BudgetService} methods so that no connection or
 * pessimistic row lock is ever held open across the external {@link AiClient#complete} call.</p>
 *
 * <h2>Pipeline</h2>
 * <ol>
 *   <li>Resolve the active {@link AiModel} (fails fast with {@code 404} before touching budgets).</li>
 *   <li>Mask the raw prompt via {@link PiiMaskingService} to obtain a {@link MaskedPrompt}.</li>
 *   <li>Reserve the estimated cost atomically.</li>
 *   <li>Call the provider and compute the exact cost; release the reservation on any failure.</li>
 *   <li>Settle the reservation and persist the {@code UsageReceipt}.</li>
 *   <li>Map the results into a {@link GatewayResponse}.</li>
 * </ol>
 *
 * <p><strong>Zero PII logging (AGENTS.md):</strong> this service never logs prompts, answers, API
 * keys, or provider payloads.</p>
 */
@Service
public class GatewayService {

    private static final int MONETARY_SCALE = 6;

    private final PiiMaskingService piiMaskingService;
    private final CostService costService;
    private final BudgetService budgetService;
    private final AiClient aiClient;

    public GatewayService(PiiMaskingService piiMaskingService,
                          CostService costService,
                          BudgetService budgetService,
                          AiClient aiClient) {
        this.piiMaskingService = Objects.requireNonNull(
                piiMaskingService, "piiMaskingService must not be null");
        this.costService = Objects.requireNonNull(costService, "costService must not be null");
        this.budgetService = Objects.requireNonNull(budgetService, "budgetService must not be null");
        this.aiClient = Objects.requireNonNull(aiClient, "aiClient must not be null");
    }

    /**
     * Runs a single proxied completion for the authenticated department.
     *
     * <p>The department and API key are always taken from the authenticated principal, never from
     * the request body.</p>
     *
     * @param authenticatedDepartment authenticated principal carrying department and API key ids
     * @param request                 validated gateway request containing a raw prompt
     * @return immutable {@link GatewayResponse} with masked prompt, usage, cost, and quota metadata
     * @throws IllegalArgumentException    if an argument is {@code null} or the model code is blank
     * @throws com.sentinelai.exception.ModelNotFoundException   if the model is unknown or inactive
     * @throws com.sentinelai.exception.DepartmentNotFoundException if the department no longer exists
     * @throws com.sentinelai.exception.BudgetExceededException  if the monthly budget is exhausted
     * @throws com.sentinelai.exception.AiProviderException      if the provider call fails
     */
    public GatewayResponse processCompletion(AuthenticatedDepartment authenticatedDepartment,
                                             GatewayRequest request) {
        Objects.requireNonNull(authenticatedDepartment, "authenticatedDepartment must not be null");
        Objects.requireNonNull(request, "request must not be null");

        AiModel model = costService.resolveActiveModel(request.model());
        MaskedPrompt maskedPrompt = piiMaskingService.mask(request.prompt());
        BigDecimal estimatedCost = costService.estimateReservationCost(model, maskedPrompt);

        BudgetReservation reservation = budgetService.reserveBudget(
                authenticatedDepartment.departmentId(), estimatedCost);

        AiCompletionResult completion;
        BudgetSettlementResult settlement;
        try {
            completion = aiClient.complete(maskedPrompt, model);
            BigDecimal exactCost = costService.calculateExactCost(
                    model, completion.inputTokens(), completion.outputTokens());
            settlement = budgetService.settleAndRecordUsage(
                    reservation,
                    authenticatedDepartment.apiKeyId(),
                    model,
                    maskedPrompt,
                    completion.inputTokens(),
                    completion.outputTokens(),
                    exactCost
            );
        } catch (RuntimeException ex) {
            releaseReservation(reservation, ex);
            throw ex;
        }

        return toResponse(model, maskedPrompt, completion, settlement);
    }

    /**
     * Releases a reservation after a failed provider call without masking the original failure.
     */
    private void releaseReservation(BudgetReservation reservation, RuntimeException originalEx) {
        try {
            budgetService.releaseReservation(reservation);
        } catch (RuntimeException releaseEx) {
            originalEx.addSuppressed(releaseEx);
        }
    }

    private static GatewayResponse toResponse(AiModel model,
                                              MaskedPrompt maskedPrompt,
                                              AiCompletionResult completion,
                                              BudgetSettlementResult settlement) {
        QuotaMetadata quota = new QuotaMetadata(
                settlement.quotaStatus(),
                normalizeScale(settlement.currentSpent()),
                normalizeScale(settlement.monthlyBudget()),
                normalizeScale(settlement.remainingBudget()),
                normalizeScale(settlement.usagePercentage()),
                settlement.warningActive()
        );

        return new GatewayResponse(
                settlement.receiptId(),
                model.getModelCode(),
                completion.content(),
                maskedPrompt.maskedText(),
                maskedPrompt.redactedEntitiesSummary(),
                completion.inputTokens(),
                completion.outputTokens(),
                normalizeScale(settlement.exactCost()),
                quota
        );
    }

    private static BigDecimal normalizeScale(BigDecimal value) {
        return value.setScale(MONETARY_SCALE, RoundingMode.HALF_UP);
    }
}
