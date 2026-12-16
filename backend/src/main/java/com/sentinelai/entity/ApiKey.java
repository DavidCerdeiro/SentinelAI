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

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * An API key issued to a {@link Department}.
 *
 * <p>Only the SHA-256 hash of the key is persisted ({@code key_hash}, 64 hex characters);
 * the plaintext key is never stored or logged. {@code key_prefix} holds a short,
 * non-sensitive display prefix.</p>
 */
@Entity
@Table(name = "api_keys")
public class ApiKey {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "department_id", nullable = false, updatable = false)
    private Department department;

    @Column(name = "key_hash", nullable = false, unique = true, length = 64, updatable = false)
    private String keyHash;

    @Column(name = "key_prefix", nullable = false, length = 16, updatable = false)
    private String keyPrefix;

    @Column(name = "label", length = 100)
    private String label;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    /** Required by JPA/Hibernate; must not be used by application code. */
    protected ApiKey() {
        // no-op
    }

    /**
     * Creates an active API key record.
     *
     * @param department owning department, never {@code null}
     * @param keyHash    SHA-256 hash of the plaintext key, exactly 64 characters
     * @param keyPrefix  non-sensitive display prefix, at most 16 characters
     * @param label      optional human readable label, at most 100 characters
     */
    public ApiKey(Department department,
                  String keyHash,
                  String keyPrefix,
                  String label) {
        this.id = UUID.randomUUID();
        this.department = Objects.requireNonNull(department, "department must not be null");
        this.keyHash = Objects.requireNonNull(keyHash, "keyHash must not be null");
        this.keyPrefix = Objects.requireNonNull(keyPrefix, "keyPrefix must not be null");
        this.label = label;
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

    public Department getDepartment() {
        return department;
    }

    public void setDepartment(Department department) {
        this.department = Objects.requireNonNull(department, "department must not be null");
    }

    public String getKeyHash() {
        return keyHash;
    }

    public String getKeyPrefix() {
        return keyPrefix;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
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

    public Instant getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(Instant revokedAt) {
        this.revokedAt = revokedAt;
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
        ApiKey that = (ApiKey) other;
        return id != null && id.equals(that.getId());
    }

    /** Stable per-class hash code, valid before and after the identifier is assigned. */
    @Override
    public int hashCode() {
        return Hibernate.getClass(this).hashCode();
    }

    @Override
    public String toString() {
        return "ApiKey{id=" + id
                + ", keyPrefix='" + keyPrefix + '\''
                + ", label='" + label + '\''
                + ", active=" + active
                + '}';
    }
}
