package com.example.collectb.pack.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.pack.entity.PackSlotRarity;

public interface PackSlotRarityRepository extends JpaRepository<PackSlotRarity, PackSlotRarity.Key> {

	List<PackSlotRarity> findByIdPackSlotIdIn(Collection<java.util.UUID> packSlotIds);
}
