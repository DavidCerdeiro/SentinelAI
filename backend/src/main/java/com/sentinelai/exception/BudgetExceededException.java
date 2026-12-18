package com.sentinelai.exception;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.UUID;

/**
 * Thrown when a department's monthly budget cannot accommodate a requested reservation.
 *
 * <p>Carries only safe, non-PII numeric quota metadata so exception handlers can construct
 * RFC 7807 {@code ProblemDetail} responses without leaking prompt data or credentials.</p>
 */
public class BudgetExceededException extends RuntimeException {

    private static final int MONETARY_SCALE = 6;

    private final UUID departmentId;
    private final BigDecimal currentSpent;
    private final BigDecimal monthlyBudget;
    private final BigDecimal requestedAmount;
    private final BigDecimal usagePercentage;

    public BudgetExceededException(UUID departmentId,
                                   BigDecimal currentSpent,
                                   BigDecimal monthlyBudget,
                                   BigDecimal requestedAmount,
                                   BigDecimal usagePercentage) {
        super("Monthly budget exceeded for department");
        this.departmentId = Objects.requireNonNull(departmentId, "departmentId must not be null");
        this.currentSpent = normalizeScale(Objects.requireNonNull(currentSpent, "currentSpent must not be null"));
        this.monthlyBudget = normalizeScale(Objects.requireNonNull(monthlyBudget, "monthlyBudget must not be null"));
        this.requestedAmount = normalizeScale(Objects.requireNonNull(requestedAmount, "requestedAmount must not be null"));
        this.usagePercentage = normalizeScale(Objects.requireNonNull(usagePercentage, "usagePercentage must not be null"));
    }

    public UUID getDepartmentId() {
        return departmentId;
    }

    public BigDecimal getCurrentSpent() {
        return currentSpent;
    }

    public BigDecimal getMonthlyBudget() {
        return monthlyBudget;
    }

    public BigDecimal getRequestedAmount() {
        return requestedAmount;
    }

    public BigDecimal getUsagePercentage() {
        return usagePercentage;
    }

    private static BigDecimal normalizeScale(BigDecimal value) {
        return value.setScale(MONETARY_SCALE, RoundingMode.HALF_UP);
    }
}
