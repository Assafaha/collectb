package com.example.collectb.commerce.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.commerce.entity.PurchaseBlockRule;

public interface PurchaseBlockRuleRepository extends JpaRepository<PurchaseBlockRule, UUID> {

	List<PurchaseBlockRule> findByRemovedAtIsNullOrderByCountryAscRegionAsc();

	boolean existsByCountryAndRegionAndRemovedAtIsNull(String country, String region);

	boolean existsByCountryAndRegionIsNullAndRemovedAtIsNull(String country);
}
