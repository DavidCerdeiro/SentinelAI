package com.sentinelai.service.budget;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable snapshot of an atomic budget reservation acquired before calling an external AI provider.
 *
 * <p>All monetary figures and percentages use {@link BigDecimal} with scale 6
 * ({@link RoundingMode#HALF_UP}), matching PostgreSQL {@code NUMERIC(14, 6)}.</p>
 *
 * @param departmentId          identifier of the department whose budget was reserved
 * @param reservedAmount        estimated cost atomically added to {@code current_spend}
 * @param spentAfterReservation department {@code current_spend} immediately after reservation
 * @param monthlyBudget         department {@code monthly_budget}
 * @param remainingBudget       remaining budget after reservation, clamped at {@code 0.000000}
 * @param usagePercentage       budget utilization percentage (0–100+ scale) after reservation
 * @param quotaStatus           resulting {@link QuotaStatus} after reservation
 */
public record BudgetReservation(
        UUID departmentId,
        BigDecimal reservedAmount,
        BigDecimal spentAfterReservation,
        BigDecimal monthlyBudget,
        BigDecimal remainingBudget,
        BigDecimal usagePercentage,
        QuotaStatus quotaStatus
) {
    private static final int SCALE = 6;

    public BudgetReservation {
        Objects.requireNonNull(departmentId, "departmentId must not be null");
        Objects.requireNonNull(reservedAmount, "reservedAmount must not be null");
        Objects.requireNonNull(spentAfterReservation, "spentAfterReservation must not be null");
        Objects.requireNonNull(monthlyBudget, "monthlyBudget must not be null");
        Objects.requireNonNull(remainingBudget, "remainingBudget must not be null");
        Objects.requireNonNull(usagePercentage, "usagePercentage must not be null");
        Objects.requireNonNull(quotaStatus, "quotaStatus must not be null");

        if (reservedAmount.signum() < 0) {
            throw new IllegalArgumentException("reservedAmount must not be negative");
        }
        if (spentAfterReservation.signum() < 0) {
            throw new IllegalArgumentException("spentAfterReservation must not be negative");
        }
        if (monthlyBudget.signum() < 0) {
            throw new IllegalArgumentException("monthlyBudget must not be negative");
        }
        if (remainingBudget.signum() < 0) {
            throw new IllegalArgumentException("remainingBudget must not be negative");
        }

        reservedAmount = reservedAmount.setScale(SCALE, RoundingMode.HALF_UP);
        spentAfterReservation = spentAfterReservation.setScale(SCALE, RoundingMode.HALF_UP);
        monthlyBudget = monthlyBudget.setScale(SCALE, RoundingMode.HALF_UP);
        remainingBudget = remainingBudget.setScale(SCALE, RoundingMode.HALF_UP);
        usagePercentage = usagePercentage.setScale(SCALE, RoundingMode.HALF_UP);
    }
}
