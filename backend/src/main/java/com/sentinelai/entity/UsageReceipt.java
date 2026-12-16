package com.sentinelai.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.Hibernate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable usage receipt: one billed AI request attributed to a department, API key and model.
 *
 * <p><strong>PII contract (AGENTS.md):</strong> {@code masked_prompt} must only ever contain text
 * that has already passed through {@code PiiMaskingService}. Unmasked prompts are never persisted,
 * which is why this entity has no {@code raw_prompt} / {@code original_prompt} column and why the
 * only supported creation path is {@link #create(Department, ApiKey, AiModel, String, int, int, BigDecimal, Map)}.</p>
 */
@Entity
@Table(name = "usage_receipts")
public class UsageReceipt {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "department_id", nullable = false, updatable = false)
    private Department department;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "api_key_id", nullable = false, updatable = false)
    private ApiKey apiKey;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ai_model_id", nullable = false, updatable = false)
    private AiModel aiModel;

    /** Already masked by {@code PiiMaskingService}; never the original prompt. */
    @Column(name = "masked_prompt", nullable = false, updatable = false, columnDefinition = "text")
    private String maskedPrompt;

    @Column(name = "prompt_tokens", nullable = false, updatable = false)
    private int promptTokens;

    @Column(name = "completion_tokens", nullable = false, updatable = false)
    private int completionTokens;

    @Column(name = "total_cost", nullable = false, updatable = false, precision = 14, scale = 6)
    private BigDecimal totalCost;

    /** Count of redacted entities per PII type, for example {@code {"EMAIL": 2, "PHONE": 1}}. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "redacted_entities_summary", nullable = false, updatable = false,
            columnDefinition = "jsonb")
    private Map<String, Integer> redactedEntitiesSummary;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA/Hibernate; application code must use {@link #create} instead. */
    protected UsageReceipt() {
        // no-op
    }

    /**
     * Creates a usage receipt.
     *
     * <p><strong>PII warning:</strong> {@code maskedPrompt} MUST be a prompt that has already been
     * processed by {@code PiiMaskingService}. This factory must never receive raw user input, and
     * callers must never reconstruct an unmasked prompt for persistence.</p>
     *
     * @param department              owning department, never {@code null}
     * @param apiKey                  API key used for the request, never {@code null}
     * @param aiModel                 AI model that served the request, never {@code null}
     * @param maskedPrompt            prompt already masked by {@code PiiMaskingService}, never {@code null}
     * @param promptTokens            non-negative prompt token count
     * @param completionTokens        non-negative completion token count
     * @param totalCost               non-negative total cost, {@code NUMERIC(14, 6)}
     * @param redactedEntitiesSummary count of redacted entities per PII type; {@code null} becomes empty
     * @return a new, not yet persisted receipt
     */
    public static UsageReceipt create(Department department,
                                      ApiKey apiKey,
                                      AiModel aiModel,
                                      String maskedPrompt,
                                      int promptTokens,
                                      int completionTokens,
                                      BigDecimal totalCost,
                                      Map<String, Integer> redactedEntitiesSummary) {
        if (promptTokens < 0) {
            throw new IllegalArgumentException("promptTokens must not be negative");
        }
        if (completionTokens < 0) {
            throw new IllegalArgumentException("completionTokens must not be negative");
        }
        if (totalCost.signum() < 0) {
            throw new IllegalArgumentException("totalCost must not be negative");
        }

        UsageReceipt receipt = new UsageReceipt();
        receipt.id = UUID.randomUUID();
        receipt.department = Objects.requireNonNull(department, "department must not be null");
        receipt.apiKey = Objects.requireNonNull(apiKey, "apiKey must not be null");
        receipt.aiModel = Objects.requireNonNull(aiModel, "aiModel must not be null");
        receipt.maskedPrompt = Objects.requireNonNull(maskedPrompt, "maskedPrompt must not be null");
        receipt.promptTokens = promptTokens;
        receipt.completionTokens = completionTokens;
        receipt.totalCost = Objects.requireNonNull(totalCost, "totalCost must not be null");
        receipt.redactedEntitiesSummary = redactedEntitiesSummary == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(redactedEntitiesSummary));
        receipt.createdAt = Instant.now();
        return receipt;
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (redactedEntitiesSummary == null) {
            redactedEntitiesSummary = Collections.emptyMap();
        }
    }

    public UUID getId() {
        return id;
    }

    public Department getDepartment() {
        return department;
    }

    public ApiKey getApiKey() {
        return apiKey;
    }

    public AiModel getAiModel() {
        return aiModel;
    }

    public String getMaskedPrompt() {
        return maskedPrompt;
    }

    public int getPromptTokens() {
        return promptTokens;
    }

    public int getCompletionTokens() {
        return completionTokens;
    }

    public BigDecimal getTotalCost() {
        return totalCost;
    }

    public Map<String, Integer> getRedactedEntitiesSummary() {
        return redactedEntitiesSummary;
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
        UsageReceipt that = (UsageReceipt) other;
        return id != null && id.equals(that.getId());
    }

    /** Stable per-class hash code, valid before and after the identifier is assigned. */
    @Override
    public int hashCode() {
        return Hibernate.getClass(this).hashCode();
    }

    @Override
    public String toString() {
        return "UsageReceipt{id=" + id
                + ", promptTokens=" + promptTokens
                + ", completionTokens=" + completionTokens
                + ", totalCost=" + totalCost
                + ", redactedEntitiesSummary=" + redactedEntitiesSummary
                + '}';
    }
}
