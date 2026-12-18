package com.sentinelai.repository;

import com.sentinelai.entity.Department;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA repository for {@link Department} aggregates.
 *
 * <p>Persistence only: business rules, transaction boundaries and DTO mapping belong to the
 * service layer (see AGENTS.md, section 2).</p>
 */
public interface DepartmentRepository extends JpaRepository<Department, UUID> {

    /**
     * Loads a department with a pessimistic write lock ({@code SELECT ... FOR UPDATE} /
     * {@code FOR NO KEY UPDATE} in PostgreSQL) so concurrent budget reservations, settlements,
     * and releases serialize on the same department row.
     *
     * @param id department identifier
     * @return the locked department, or empty when no department exists with {@code id}
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM Department d WHERE d.id = :id")
    Optional<Department> findByIdForUpdate(@Param("id") UUID id);
}
