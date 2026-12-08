package com.example.collectb.pack.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.pack.entity.PackSlotTemplate;

public interface PackSlotTemplateRepository extends JpaRepository<PackSlotTemplate, UUID> {

	List<PackSlotTemplate> findByPackDefinitionId(UUID packDefinitionId);

	List<PackSlotTemplate> findByPackSlotId(UUID packSlotId);
}
