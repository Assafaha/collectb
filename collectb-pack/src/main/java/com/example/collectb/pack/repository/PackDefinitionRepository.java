package com.example.collectb.pack.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.collectb.pack.entity.PackDefinition;
import com.example.collectb.pack.model.PackDefinitionStatus;

public interface PackDefinitionRepository extends JpaRepository<PackDefinition, UUID> {

	List<PackDefinition> findByBrandIdOrderByCreatedAtDesc(UUID brandId);

	/** Blocks a concurrent retire (or other change) of the definition until the caller's transaction ends. */
	@Query(value = "SELECT 1 FROM pack_definition WHERE pack_definition_id = :id FOR SHARE", nativeQuery = true)
	Integer lockForShare(@Param("id") UUID packDefinitionId);

	List<PackDefinition> findByStatusOrderByCreatedAtDesc(PackDefinitionStatus status);

	/** Brand-scoped lookup: another brand's pack is indistinguishable from a missing one. */
	Optional<PackDefinition> findByPackDefinitionIdAndBrandId(UUID packDefinitionId, UUID brandId);
}
