package com.example.collectb.pack.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.pack.entity.PackSlot;

public interface PackSlotRepository extends JpaRepository<PackSlot, UUID> {

	List<PackSlot> findByPackDefinitionIdOrderBySlotOrder(UUID packDefinitionId);
}
