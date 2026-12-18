package com.sentinelai.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.Hibernate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A business department (tenant) that owns API keys, an AI spending budget and rate limits.
 *
 * <p>Maps {@code departments} from {@code V1__init_schema.sql}. Monetary values use
 * {@link BigDecimal} ({@code NUMERIC(14, 6)}) and timestamps use UTC {@link Instant}
 * ({@code TIMESTAMPTZ}). Optimistic locking is provided by {@link #version}.</p>
 */
@Entity
@Table(name = "departments")
public class Department {

    private static final int MONETARY_SCALE = 6;
    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal ZERO_SCALED = BigDecimal.ZERO.setScale(MONETARY_SCALE, RoundingMode.HALF_UP);
    private static final BigDecimal ONE_HUNDRED_SCALED = ONE_HUNDRED.setScale(MONETARY_SCALE, RoundingMode.HALF_UP);

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "name", nullable = false, unique = true, length = 100)
    private String name;

    @Column(name = "monthly_budget", nullable = false, precision = 14, scale = 6)
    private BigDecimal monthlyBudget;

    @Column(name = "current_spend", nullable = false, precision = 14, scale = 6)
    private BigDecimal currentSpend;

    @Column(name = "alert_threshold_pct", nullable = false)
    private short alertThresholdPct;

    @Column(name = "rpm_limit", nullable = false)
    private int rpmLimit;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Required by JPA/Hibernate; must not be used by application code. */
    protected Department() {
        // no-op
    }

    /**
     * Creates a new department with zero spend.
     *
     * @param name              unique department name, at most 100 characters
     * @param monthlyBudget     non-negative monthly budget
     * @param alertThresholdPct budget alert threshold between 1 and 100
     * @param rpmLimit          requests-per-minute limit, greater than zero
     */
    public Department(String name,
                      BigDecimal monthlyBudget,
                      short alertThresholdPct,
                      int rpmLimit) {
        this.id = UUID.randomUUID();
        this.name = Objects.requireNonNull(name, "name must not be null");
        this.monthlyBudget = Objects.requireNonNull(monthlyBudget, "monthlyBudget must not be null");
        this.currentSpend = BigDecimal.ZERO;
        this.alertThresholdPct = alertThresholdPct;
        this.rpmLimit = rpmLimit;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = Objects.requireNonNull(name, "name must not be null");
    }

    public BigDecimal getMonthlyBudget() {
        return monthlyBudget;
    }

    public void setMonthlyBudget(BigDecimal monthlyBudget) {
        this.monthlyBudget = Objects.requireNonNull(monthlyBudget, "monthlyBudget must not be null");
    }

    public BigDecimal getCurrentSpend() {
        return currentSpend;
    }

    public void setCurrentSpend(BigDecimal currentSpend) {
        this.currentSpend = Objects.requireNonNull(currentSpend, "currentSpend must not be null");
    }

    public short getAlertThresholdPct() {
        return alertThresholdPct;
    }

    public void setAlertThresholdPct(short alertThresholdPct) {
        this.alertThresholdPct = alertThresholdPct;
    }

    public int getRpmLimit() {
        return rpmLimit;
    }

    public void setRpmLimit(int rpmLimit) {
        this.rpmLimit = rpmLimit;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /**
     * Returns {@code true} if accumulated spend has reached or exceeded {@code monthlyBudget}
     * (including when {@code monthlyBudget} is zero).
     */
    public boolean hasReachedOrExceededBudget() {
        return this.currentSpend.compareTo(this.monthlyBudget) >= 0;
    }

    /**
     * Returns {@code true} if accumulated spend has reached or exceeded {@code alertThresholdPct}
     * percent of {@code monthlyBudget}, evaluated via exact cross-multiplication to avoid
     * division rounding artifacts.
     */
    public boolean hasReachedAlertThreshold() {
        if (this.monthlyBudget.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        return this.currentSpend.multiply(ONE_HUNDRED)
                .compareTo(this.monthlyBudget.multiply(BigDecimal.valueOf(this.alertThresholdPct))) >= 0;
    }

    /**
     * Returns {@code true} if the department has remaining monthly budget and can accommodate
     * {@code estimatedCost} without exceeding {@code monthlyBudget}.
     */
    public boolean canAccommodate(BigDecimal estimatedCost) {
        BigDecimal normalized = requireNonNegative(estimatedCost, "estimatedCost");
        if (hasReachedOrExceededBudget()) {
            return false;
        }
        return this.currentSpend.add(normalized).compareTo(this.monthlyBudget) <= 0;
    }

    /**
     * Atomically adds a reserved estimated cost to {@code currentSpend} at scale 6
     * ({@link RoundingMode#HALF_UP}).
     */
    public void reserveSpend(BigDecimal estimatedCost) {
        BigDecimal normalized = requireNonNegative(estimatedCost, "estimatedCost");
        this.currentSpend = normalizeMonetary(this.currentSpend.add(normalized));
    }

    /**
     * Reconciles a previously reserved amount against the actual {@code exactCost} of a completed
     * AI call ({@code currentSpend - reservedAmount + exactCost}), clamping at {@code 0.000000}.
     */
    public void reconcileSpend(BigDecimal reservedAmount, BigDecimal exactCost) {
        BigDecimal normalizedReserved = requireNonNegative(reservedAmount, "reservedAmount");
        BigDecimal normalizedExact = requireNonNegative(exactCost, "exactCost");
        BigDecimal reconciled = this.currentSpend.subtract(normalizedReserved).add(normalizedExact);
        this.currentSpend = reconciled.signum() < 0 ? ZERO_SCALED : normalizeMonetary(reconciled);
    }

    /**
     * Releases a previously reserved amount after a failed or aborted AI call
     * ({@code currentSpend - reservedAmount}), clamping at {@code 0.000000}.
     */
    public void releaseSpend(BigDecimal reservedAmount) {
        BigDecimal normalizedReserved = requireNonNegative(reservedAmount, "reservedAmount");
        BigDecimal released = this.currentSpend.subtract(normalizedReserved);
        this.currentSpend = released.signum() < 0 ? ZERO_SCALED : normalizeMonetary(released);
    }

    /**
     * Returns remaining monthly budget ({@code monthlyBudget - currentSpend}), clamped at
     * {@code 0.000000} and scaled to 6 decimal places ({@link RoundingMode#HALF_UP}).
     */
    public BigDecimal calculateRemainingBudget() {
        BigDecimal remaining = this.monthlyBudget.subtract(this.currentSpend);
        return remaining.signum() < 0 ? ZERO_SCALED : normalizeMonetary(remaining);
    }

    /**
     * Returns budget utilization as a percentage on the 0–100+ scale (matching
     * {@code alertThresholdPct}), scaled to 6 decimal places ({@link RoundingMode#HALF_UP}).
     * Guards against division by zero by returning {@code 100.000000} when {@code monthlyBudget}
     * is zero.
     */
    public BigDecimal calculateUsagePercentage() {
        if (this.monthlyBudget.compareTo(BigDecimal.ZERO) <= 0) {
            return ONE_HUNDRED_SCALED;
        }
        return this.currentSpend.multiply(ONE_HUNDRED)
                .divide(this.monthlyBudget, MONETARY_SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal normalizeMonetary(BigDecimal value) {
        return value.setScale(MONETARY_SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal requireNonNegative(BigDecimal value, String fieldName) {
        if (value == null) {
            throw new IllegalArgumentException(fieldName + " must not be null");
        }
        if (value.signum() < 0) {
            throw new IllegalArgumentException(fieldName + " must not be negative");
        }
        return normalizeMonetary(value);
    }

    /**
     * Identity-based equality that stays correct for Hibernate lazy proxies:
     * the proxy class is normalised with {@link Hibernate#getClass(Object)} and only
     * the assigned identifier is compared, so uninitialised proxies are never triggered.
     */
    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (other == null || Hibernate.getClass(this) != Hibernate.getClass(other)) {
            return false;
        }
        Department that = (Department) other;
        return id != null && id.equals(that.getId());
    }

    /** Stable per-class hash code, valid before and after the identifier is assigned. */
    @Override
    public int hashCode() {
        return Hibernate.getClass(this).hashCode();
    }

    @Override
    public String toString() {
        return "Department{id=" + id
                + ", name='" + name + '\''
                + ", monthlyBudget=" + monthlyBudget
                + ", currentSpend=" + currentSpend
                + ", alertThresholdPct=" + alertThresholdPct
                + ", rpmLimit=" + rpmLimit
                + ", version=" + version
                + '}';
    }
}
