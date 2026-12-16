package com.sentinelai.repository;

import com.sentinelai.entity.AiModel;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA repository for {@link AiModel} catalogue entries.
 */
public interface AiModelRepository extends JpaRepository<AiModel, UUID> {

    /**
     * Finds an active model by its public model code.
     *
     * @param modelCode unique model code, for example {@code gpt-4o-mini}
     * @return the active model, or empty when the code is unknown or the model is disabled
     */
    Optional<AiModel> findByModelCodeAndActiveTrue(String modelCode);
}
