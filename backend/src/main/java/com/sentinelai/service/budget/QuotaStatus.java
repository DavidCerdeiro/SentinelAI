package com.sentinelai.service.budget;

/**
 * Monthly budget consumption status for a department.
 *
 * <ul>
 *   <li>{@link #NORMAL}: usage strictly below {@code alert_threshold_pct}.</li>
 *   <li>{@link #WARNING}: usage at or above {@code alert_threshold_pct} and strictly below 100%.</li>
 *   <li>{@link #EXCEEDED}: usage at or above 100% of {@code monthly_budget} (including when
 *       {@code monthly_budget} is zero).</li>
 * </ul>
 */
public enum QuotaStatus {
    NORMAL,
    WARNING,
    EXCEEDED
}
