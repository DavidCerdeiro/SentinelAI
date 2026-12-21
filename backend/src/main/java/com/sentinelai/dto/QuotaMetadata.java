package com.sentinelai.dto;

import com.sentinelai.service.budget.QuotaStatus;

import java.math.BigDecimal;

/**
 * Monthly quota snapshot returned alongside a proxy completion.
 *
 * <p>All monetary figures and percentages use {@link BigDecimal} with scale 6
 * ({@code RoundingMode.HALF_UP}), matching PostgreSQL {@code NUMERIC(14, 6)}.</p>
 *
 * @param status          quota status after the request was settled
 * @param currentSpent    department {@code current_spend} after settlement
 * @param monthlyBudget   department {@code monthly_budget}
 * @param remainingBudget remaining monthly budget, clamped at {@code 0.000000}
 * @param usagePercentage budget utilization percentage (0–100+ scale)
 * @param warningActive   {@code true} when usage reached or exceeded the alert threshold
 */
public record QuotaMetadata(
        QuotaStatus status,
        BigDecimal currentSpent,
        BigDecimal monthlyBudget,
        BigDecimal remainingBudget,
        BigDecimal usagePercentage,
        boolean warningActive
) {
}
