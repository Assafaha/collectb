package com.example.collectb.brand.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.collectb.brand.entity.BrandCommercialTerms;

public interface BrandCommercialTermsRepository extends JpaRepository<BrandCommercialTerms, UUID> {

	/** The version in force at the instant: the latest one that had taken effect by then. */
	Optional<BrandCommercialTerms> findFirstByBrandIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
			UUID brandId, Instant at);

	List<BrandCommercialTerms> findByBrandIdOrderByEffectiveFromDesc(UUID brandId);

	boolean existsByBrandIdAndEffectiveFrom(UUID brandId, Instant effectiveFrom);
}
