package com.example.collectb.pack.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.pack.entity.PackDefinition;
import com.example.collectb.pack.model.PackDefinitionStatus;

public interface PackDefinitionRepository extends JpaRepository<PackDefinition, UUID> {

	List<PackDefinition> findByBrandIdOrderByCreatedAtDesc(UUID brandId);

	List<PackDefinition> findByStatusOrderByCreatedAtDesc(PackDefinitionStatus status);

	/** Brand-scoped lookup: another brand's pack is indistinguishable from a missing one. */
	Optional<PackDefinition> findByPackDefinitionIdAndBrandId(UUID packDefinitionId, UUID brandId);
}
