package com.example.collectb.catalog.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.catalog.entity.Rarity;

public interface RarityRepository extends JpaRepository<Rarity, UUID> {

	List<Rarity> findByBrandIdOrderBySortOrder(UUID brandId);

	Optional<Rarity> findByRarityIdAndBrandId(UUID rarityId, UUID brandId);

	boolean existsByBrandIdAndNameIgnoreCase(UUID brandId, String name);
}
