package com.sentinelai.repository;

import com.sentinelai.entity.ApiKey;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA repository for {@link ApiKey} records.
 *
 * <p>Lookups always use the SHA-256 hash produced by {@code ApiKeyHasher}; plaintext API keys are
 * never stored, queried or logged (see AGENTS.md, section 1).</p>
 */
public interface ApiKeyRepository extends JpaRepository<ApiKey, UUID> {

    /**
     * Finds an active API key by its SHA-256 hash, fetching the owning department eagerly so the
     * authentication filter can read rate limits and budgets after the transaction closes.
     *
     * @param keyHash 64-character hexadecimal SHA-256 hash of the presented key
     * @return the active key with its department, or empty when the key is unknown or revoked
     */
    @EntityGraph(attributePaths = "department")
    Optional<ApiKey> findByKeyHashAndActiveTrue(String keyHash);
}
