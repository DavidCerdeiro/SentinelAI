package com.sentinelai.service.budget;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable result of reconciling a prior {@link BudgetReservation} against the actual cost of a
 * completed AI call and persisting its {@code UsageReceipt}.
 *
 * <p>{@code warningActive} is {@code true} whenever the department has reached or exceeded its
 * configured {@code alert_threshold_pct} (that is, {@link QuotaStatus#WARNING} or
 * {@link QuotaStatus#EXCEEDED}).</p>
 *
 * @param receiptId       identifier of the persisted {@code UsageReceipt}
 * @param exactCost       actual billed cost recorded on the receipt (scale 6)
 * @param currentSpent    department {@code current_spend} after reconciliation (scale 6)
 * @param monthlyBudget   department {@code monthly_budget} (scale 6)
 * @param remainingBudget remaining monthly budget after reconciliation, clamped at {@code 0.000000}
 * @param usagePercentage budget utilization percentage (0–100+ scale) after reconciliation
 * @param quotaStatus     resulting {@link QuotaStatus} after reconciliation
 * @param warningActive   {@code true} when usage has reached or exceeded the department alert threshold
 */
public record BudgetSettlementResult(
        UUID receiptId,
        BigDecimal exactCost,
        BigDecimal currentSpent,
        BigDecimal monthlyBudget,
        BigDecimal remainingBudget,
        BigDecimal usagePercentage,
        QuotaStatus quotaStatus,
        boolean warningActive
) {
    private static final int SCALE = 6;

    public BudgetSettlementResult {
        Objects.requireNonNull(receiptId, "receiptId must not be null");
        Objects.requireNonNull(exactCost, "exactCost must not be null");
        Objects.requireNonNull(currentSpent, "currentSpent must not be null");
        Objects.requireNonNull(monthlyBudget, "monthlyBudget must not be null");
        Objects.requireNonNull(remainingBudget, "remainingBudget must not be null");
        Objects.requireNonNull(usagePercentage, "usagePercentage must not be null");
        Objects.requireNonNull(quotaStatus, "quotaStatus must not be null");

        if (exactCost.signum() < 0) {
            throw new IllegalArgumentException("exactCost must not be negative");
        }
        if (currentSpent.signum() < 0) {
            throw new IllegalArgumentException("currentSpent must not be negative");
        }
        if (monthlyBudget.signum() < 0) {
            throw new IllegalArgumentException("monthlyBudget must not be negative");
        }
        if (remainingBudget.signum() < 0) {
            throw new IllegalArgumentException("remainingBudget must not be negative");
        }

        exactCost = exactCost.setScale(SCALE, RoundingMode.HALF_UP);
        currentSpent = currentSpent.setScale(SCALE, RoundingMode.HALF_UP);
        monthlyBudget = monthlyBudget.setScale(SCALE, RoundingMode.HALF_UP);
        remainingBudget = remainingBudget.setScale(SCALE, RoundingMode.HALF_UP);
        usagePercentage = usagePercentage.setScale(SCALE, RoundingMode.HALF_UP);
    }
}
