package com.sentinelai.repository;

import com.sentinelai.entity.Department;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/**
 * Spring Data JPA repository for {@link Department} aggregates.
 *
 * <p>Persistence only: business rules, transaction boundaries and DTO mapping belong to the
 * service layer (see AGENTS.md, section 2).</p>
 */
public interface DepartmentRepository extends JpaRepository<Department, UUID> {
}
