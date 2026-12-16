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
