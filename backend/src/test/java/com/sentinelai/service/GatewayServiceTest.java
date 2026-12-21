package com.sentinelai.service;

import com.sentinelai.client.AiClient;
import com.sentinelai.client.AiCompletionResult;
import com.sentinelai.dto.GatewayRequest;
import com.sentinelai.entity.AiModel;
import com.sentinelai.security.AuthenticatedDepartment;
import com.sentinelai.service.budget.BudgetReservation;
import com.sentinelai.service.budget.BudgetService;
import com.sentinelai.service.budget.QuotaStatus;
import com.sentinelai.service.pii.MaskedPrompt;
import com.sentinelai.service.pii.PiiMaskingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Focused Mockito unit tests for {@link GatewayService} compensation behavior.
 *
 * <p>No Spring context, database, or network is involved: the pipeline is stubbed up to
 * settlement so the test can assert that a settlement failure releases the prior reservation and
 * propagates the original exception unchanged.</p>
 */
class GatewayServiceTest {

    private static final String MODEL_CODE = "gpt-test";
    private static final String RAW_PROMPT = "Summarize the quarterly engineering roadmap.";
    private static final int INPUT_TOKENS = 12;
    private static final int OUTPUT_TOKENS = 34;
    private static final BigDecimal RESERVED_AMOUNT = new BigDecimal("0.001000");
    private static final BigDecimal EXACT_COST = new BigDecimal("0.002000");
    private static final BigDecimal MONTHLY_BUDGET = new BigDecimal("1.000000");

    private final PiiMaskingService piiMaskingService = new PiiMaskingService();
    private final CostService costService = mock(CostService.class);
    private final BudgetService budgetService = mock(BudgetService.class);
    private final AiClient aiClient = mock(AiClient.class);

    private final UUID departmentId = UUID.randomUUID();
    private final UUID apiKeyId = UUID.randomUUID();
    private final AiModel model = new AiModel(
            MODEL_CODE,
            "test",
            new BigDecimal("0.150000"),
            new BigDecimal("0.600000")
    );
    private final AuthenticatedDepartment principal = new AuthenticatedDepartment(
            departmentId, apiKeyId, "Gateway Service Test", 100);
    private final GatewayRequest request = new GatewayRequest(MODEL_CODE, RAW_PROMPT);
    private final MaskedPrompt maskedPrompt = piiMaskingService.mask(RAW_PROMPT);
    private final BudgetReservation reservation = new BudgetReservation(
            departmentId,
            RESERVED_AMOUNT,
            RESERVED_AMOUNT,
            MONTHLY_BUDGET,
            MONTHLY_BUDGET.subtract(RESERVED_AMOUNT),
            new BigDecimal("0.100000"),
            QuotaStatus.NORMAL
    );

    private final GatewayService gatewayService = new GatewayService(
            piiMaskingService, costService, budgetService, aiClient);

    @BeforeEach
    void stubPipelineUpToSettlement() {
        when(costService.resolveActiveModel(MODEL_CODE)).thenReturn(model);
        when(costService.estimateReservationCost(model, maskedPrompt)).thenReturn(RESERVED_AMOUNT);
        when(budgetService.reserveBudget(departmentId, RESERVED_AMOUNT)).thenReturn(reservation);
        when(aiClient.complete(maskedPrompt, model)).thenReturn(
                new AiCompletionResult("Stubbed completion", INPUT_TOKENS, OUTPUT_TOKENS));
        when(costService.calculateExactCost(model, INPUT_TOKENS, OUTPUT_TOKENS))
                .thenReturn(EXACT_COST);
    }

    @Test
    void settlementFailureReleasesReservationAndPropagatesOriginalException() {
        RuntimeException settlementFailure = new IllegalStateException("settlement failed");
        when(budgetService.settleAndRecordUsage(
                reservation,
                apiKeyId,
                model,
                maskedPrompt,
                INPUT_TOKENS,
                OUTPUT_TOKENS,
                EXACT_COST
        )).thenThrow(settlementFailure);

        RuntimeException thrown = assertThrows(
                RuntimeException.class,
                () -> gatewayService.processCompletion(principal, request)
        );

        assertSame(settlementFailure, thrown,
                "the original settlement exception must propagate unchanged");
        assertEquals(0, thrown.getSuppressed().length,
                "a successful compensating release must not add suppressed exceptions");
        verify(budgetService).releaseReservation(reservation);
    }

    @Test
    void settlementFailureAttachesSecondaryReleaseFailureAsSuppressed() {
        RuntimeException settlementFailure = new IllegalArgumentException("settlement failed");
        RuntimeException releaseFailure = new IllegalStateException("release failed");
        when(budgetService.settleAndRecordUsage(
                reservation,
                apiKeyId,
                model,
                maskedPrompt,
                INPUT_TOKENS,
                OUTPUT_TOKENS,
                EXACT_COST
        )).thenThrow(settlementFailure);
        doThrow(releaseFailure).when(budgetService).releaseReservation(reservation);

        RuntimeException thrown = assertThrows(
                RuntimeException.class,
                () -> gatewayService.processCompletion(principal, request)
        );

        assertSame(settlementFailure, thrown,
                "the original settlement exception must never be masked by the release failure");
        Throwable[] suppressed = thrown.getSuppressed();
        assertEquals(1, suppressed.length,
                "the secondary release failure must be attached as suppressed");
        assertSame(releaseFailure, suppressed[0]);
        verify(budgetService).releaseReservation(reservation);
    }
}
