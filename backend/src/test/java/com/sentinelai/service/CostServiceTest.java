package com.sentinelai.service;

import com.sentinelai.entity.AiModel;
import com.sentinelai.exception.ModelNotFoundException;
import com.sentinelai.repository.AiModelRepository;
import com.sentinelai.service.pii.MaskedPrompt;
import com.sentinelai.service.pii.PiiMaskingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CostServiceTest {

    @Mock
    private AiModelRepository aiModelRepository;

    private CostService costService;

    @BeforeEach
    void setUp() {
        costService = new CostService(aiModelRepository);
    }

    private static AiModel model(String code, String inputCost, String outputCost) {
        return new AiModel(code, "test-provider", new BigDecimal(inputCost), new BigDecimal(outputCost));
    }

    @Test
    void resolveActiveModelReturnsModelWhenRepositoryFindsActiveMatch() {
        AiModel activeModel = model("gpt-4o-mini", "0.150000", "0.600000");
        when(aiModelRepository.findByModelCodeAndActiveTrue("gpt-4o-mini"))
                .thenReturn(Optional.of(activeModel));

        AiModel resolved = costService.resolveActiveModel("gpt-4o-mini");

        assertSame(activeModel, resolved);
        verify(aiModelRepository).findByModelCodeAndActiveTrue("gpt-4o-mini");
    }

    @Test
    void resolveActiveModelThrowsModelNotFoundWhenRepositoryReturnsEmpty() {
        when(aiModelRepository.findByModelCodeAndActiveTrue("unknown-model"))
                .thenReturn(Optional.empty());

        ModelNotFoundException exception = assertThrows(
                ModelNotFoundException.class,
                () -> costService.resolveActiveModel("unknown-model")
        );

        assertEquals("unknown-model", exception.getModelIdentifier());
        verify(aiModelRepository).findByModelCodeAndActiveTrue("unknown-model");
    }

    @Test
    void resolveActiveModelRejectsNullOrBlankModelIdentifier() {
        for (String invalidIdentifier : new String[]{null, "", "   "}) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> costService.resolveActiveModel(invalidIdentifier)
            );
        }

        verifyNoInteractions(aiModelRepository);
    }

    @Test
    void calculateExactCostFromZeroTokensReturnsZeroWithScaleSix() {
        AiModel aiModel = model("gpt-4o-mini", "0.150000", "0.600000");

        BigDecimal cost = costService.calculateExactCost(aiModel, 0, 0);

        assertEquals(new BigDecimal("0.000000"), cost);
        assertEquals(6, cost.scale());
    }

    @Test
    void calculateExactCostUsesPerMillionTariffsWithScaleSix() {
        AiModel aiModel = model("gpt-4o-mini", "0.150000", "0.600000");

        BigDecimal cost = costService.calculateExactCost(aiModel, 1_000_000, 2_000_000);

        assertEquals(new BigDecimal("1.350000"), cost);
        assertEquals(6, cost.scale());
    }

    @Test
    void calculateExactCostRoundsHalfUpAtSeventhDecimalDigit() {
        AiModel midpointModel = model("midpoint-model", "0.500000", "0.000000");
        AiModel belowMidpointModel = model("below-model", "0.499999", "0.000000");

        BigDecimal midpointCost = costService.calculateExactCost(midpointModel, 1, 0);
        BigDecimal belowMidpointCost = costService.calculateExactCost(belowMidpointModel, 1, 0);

        assertEquals(new BigDecimal("0.000001"), midpointCost);
        assertEquals(6, midpointCost.scale());
        assertEquals(new BigDecimal("0.000000"), belowMidpointCost);
        assertEquals(6, belowMidpointCost.scale());
    }

    @Test
    void calculateExactCostHandlesLargeTokenVolumeWithoutOverflowOrPrecisionLoss() {
        AiModel aiModel = model("large-model", "1.000000", "2.000000");
        int largeTokenCount = Integer.MAX_VALUE;

        BigDecimal cost = costService.calculateExactCost(
                aiModel,
                largeTokenCount,
                largeTokenCount
        );

        assertEquals(new BigDecimal("6442.450941"), cost);
        assertEquals(6, cost.scale());
    }

    @Test
    void calculateExactCostRejectsNullModel() {
        assertThrows(
                NullPointerException.class,
                () -> costService.calculateExactCost(null, 10, 10)
        );
        verifyNoInteractions(aiModelRepository);
    }

    @Test
    void calculateExactCostRejectsNegativeTokenCounts() {
        AiModel aiModel = model("gpt-4o-mini", "0.150000", "0.600000");

        assertThrows(
                IllegalArgumentException.class,
                () -> costService.calculateExactCost(aiModel, -1, 10)
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> costService.calculateExactCost(aiModel, 10, -1)
        );
        verifyNoInteractions(aiModelRepository);
    }

    @Test
    void estimateReservationCostUsesMaskedTextLengthHeuristic() {
        PiiMaskingService piiMaskingService = new PiiMaskingService();
        MaskedPrompt maskedPrompt = piiMaskingService.mask("Email admin@example.com now");
        AiModel aiModel = model("gpt-4o-mini", "2.000000", "1.000000");

        assertEquals("Email [EMAIL_1] now", maskedPrompt.maskedText());
        assertEquals(19, maskedPrompt.maskedText().length());

        BigDecimal reservation = costService.estimateReservationCost(aiModel, maskedPrompt);

        // ceil(19 / 4) = 5 input tokens; 512 output tokens:
        // (5 * 2.000000 + 512 * 1.000000) / 1_000_000 = 0.000522
        assertEquals(new BigDecimal("0.000522"), reservation);
        assertEquals(6, reservation.scale());
    }

    @Test
    void estimateReservationCostUsesMinimumOneInputTokenForEmptyPrompt() {
        PiiMaskingService piiMaskingService = new PiiMaskingService();
        MaskedPrompt emptyPrompt = piiMaskingService.mask("");
        AiModel aiModel = model("gpt-4o-mini", "3.000000", "1.000000");

        BigDecimal reservation = costService.estimateReservationCost(aiModel, emptyPrompt);

        // max(1, ceil(0 / 4)) = 1 input token; 512 output tokens:
        // (1 * 3.000000 + 512 * 1.000000) / 1_000_000 = 0.000515
        assertEquals(new BigDecimal("0.000515"), reservation);
        assertEquals(6, reservation.scale());
    }

    @Test
    void estimateReservationCostRejectsNullArguments() {
        PiiMaskingService piiMaskingService = new PiiMaskingService();
        MaskedPrompt maskedPrompt = piiMaskingService.mask("No PII here");
        AiModel aiModel = model("gpt-4o-mini", "0.150000", "0.600000");

        assertThrows(
                NullPointerException.class,
                () -> costService.estimateReservationCost(null, maskedPrompt)
        );
        assertThrows(
                NullPointerException.class,
                () -> costService.estimateReservationCost(aiModel, null)
        );
        verifyNoInteractions(aiModelRepository);
    }
}
