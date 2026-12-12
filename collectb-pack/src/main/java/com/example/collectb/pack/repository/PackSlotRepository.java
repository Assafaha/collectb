package com.example.collectb.pack.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.example.collectb.pack.entity.PackSlot;

public interface PackSlotRepository extends JpaRepository<PackSlot, UUID> {

	List<PackSlot> findByPackDefinitionIdOrderBySlotOrder(UUID packDefinitionId);
	/** Bulk delete that runs at once, so replacement rows cannot collide with the old ones. */
	@Modifying
	@Query("delete from PackSlot e where e.packDefinitionId = :packDefinitionId")
	void deleteByPackDefinitionId(UUID packDefinitionId);
}
