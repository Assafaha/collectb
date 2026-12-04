package com.example.collectb.adc.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.collectb.adc.entity.IssuanceRequest;

public interface IssuanceRequestRepository extends JpaRepository<IssuanceRequest, UUID> {

	Optional<IssuanceRequest> findByBrandIdAndRequestedByUserIdAndIdempotencyKey(UUID brandId, UUID requestedByUserId,
			String idempotencyKey);

	/** Atomic insert-if-absent on the unique key; returns 1 if this call created the row, 0 if it already existed. */
	@Modifying
	@Query(value = """
			INSERT INTO issuance_request (request_id, brand_id, requested_by_user_id, idempotency_key, template_id,
			                              collector_id, fingerprint)
			VALUES (:requestId, :brandId, :userId, :key, :templateId, :collectorId, :fingerprint)
			ON CONFLICT (brand_id, requested_by_user_id, idempotency_key) DO NOTHING
			""", nativeQuery = true)
	int insertIfAbsent(@Param("requestId") UUID requestId, @Param("brandId") UUID brandId, @Param("userId") UUID userId,
			@Param("key") String key, @Param("templateId") UUID templateId, @Param("collectorId") UUID collectorId,
			@Param("fingerprint") String fingerprint);
}
