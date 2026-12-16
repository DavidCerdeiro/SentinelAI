package com.sentinelai.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.Hibernate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A billable AI model (for example an OpenAI or Anthropic model code) with its
 * per-million-token pricing.
 *
 * <p>Costs are stored as {@link BigDecimal} mapped to {@code NUMERIC(14, 6)} so that
 * monetary arithmetic never uses {@code double}/{@code float}.</p>
 */
@Entity
@Table(name = "ai_models")
public class AiModel {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "model_code", nullable = false, unique = true, length = 100)
    private String modelCode;

    @Column(name = "provider", nullable = false, length = 50)
    private String provider;

    @Column(name = "input_cost_per_1m_tokens", nullable = false, precision = 14, scale = 6)
    private BigDecimal inputCostPer1mTokens;

    @Column(name = "output_cost_per_1m_tokens", nullable = false, precision = 14, scale = 6)
    private BigDecimal outputCostPer1mTokens;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA/Hibernate; must not be used by application code. */
    protected AiModel() {
        // no-op
    }

    /**
     * Creates an active AI model definition.
     *
     * @param modelCode             unique model code, at most 100 characters
     * @param provider              provider name, at most 50 characters
     * @param inputCostPer1mTokens  non-negative input cost per 1M tokens
     * @param outputCostPer1mTokens non-negative output cost per 1M tokens
     */
    public AiModel(String modelCode,
                   String provider,
                   BigDecimal inputCostPer1mTokens,
                   BigDecimal outputCostPer1mTokens) {
        this.id = UUID.randomUUID();
        this.modelCode = Objects.requireNonNull(modelCode, "modelCode must not be null");
        this.provider = Objects.requireNonNull(provider, "provider must not be null");
        this.inputCostPer1mTokens =
                Objects.requireNonNull(inputCostPer1mTokens, "inputCostPer1mTokens must not be null");
        this.outputCostPer1mTokens =
                Objects.requireNonNull(outputCostPer1mTokens, "outputCostPer1mTokens must not be null");
        this.active = true;
        this.createdAt = Instant.now();
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public String getModelCode() {
        return modelCode;
    }

    public void setModelCode(String modelCode) {
        this.modelCode = Objects.requireNonNull(modelCode, "modelCode must not be null");
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = Objects.requireNonNull(provider, "provider must not be null");
    }

    public BigDecimal getInputCostPer1mTokens() {
        return inputCostPer1mTokens;
    }

    public void setInputCostPer1mTokens(BigDecimal inputCostPer1mTokens) {
        this.inputCostPer1mTokens =
                Objects.requireNonNull(inputCostPer1mTokens, "inputCostPer1mTokens must not be null");
    }

    public BigDecimal getOutputCostPer1mTokens() {
        return outputCostPer1mTokens;
    }

    public void setOutputCostPer1mTokens(BigDecimal outputCostPer1mTokens) {
        this.outputCostPer1mTokens =
                Objects.requireNonNull(outputCostPer1mTokens, "outputCostPer1mTokens must not be null");
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public Instant getCreatedAt() {
        return createdAt;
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
        AiModel that = (AiModel) other;
        return id != null && id.equals(that.getId());
    }

    /** Stable per-class hash code, valid before and after the identifier is assigned. */
    @Override
    public int hashCode() {
        return Hibernate.getClass(this).hashCode();
    }

    @Override
    public String toString() {
        return "AiModel{id=" + id
                + ", modelCode='" + modelCode + '\''
                + ", provider='" + provider + '\''
                + ", inputCostPer1mTokens=" + inputCostPer1mTokens
                + ", outputCostPer1mTokens=" + outputCostPer1mTokens
                + ", active=" + active
                + '}';
    }
}
