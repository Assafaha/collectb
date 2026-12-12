package com.example.collectb.pack.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.example.collectb.pack.entity.PackSlotTemplate;

public interface PackSlotTemplateRepository extends JpaRepository<PackSlotTemplate, UUID> {

	List<PackSlotTemplate> findByPackDefinitionId(UUID packDefinitionId);

	List<PackSlotTemplate> findByPackSlotId(UUID packSlotId);
	/** Bulk delete that runs at once, so replacement rows cannot collide with the old ones. */
	@Modifying
	@Query("delete from PackSlotTemplate e where e.packDefinitionId = :packDefinitionId")
	void deleteByPackDefinitionId(UUID packDefinitionId);
}
