package com.example.collectb.adc.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.collectb.adc.entity.OwnershipRecord;

import jakarta.persistence.LockModeType;

public interface OwnershipRecordRepository extends JpaRepository<OwnershipRecord, UUID> {

	@Query("select o from OwnershipRecord o where o.adcId = :adcId and o.validTo is null")
	Optional<OwnershipRecord> findOpenByAdcId(@Param("adcId") UUID adcId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select o from OwnershipRecord o where o.adcId = :adcId and o.validTo is null")
	Optional<OwnershipRecord> findOpenByAdcIdForUpdate(@Param("adcId") UUID adcId);

	List<OwnershipRecord> findByAdcIdOrderByValidFromAscCreatedAtAsc(UUID adcId);
}
