package com.example.collectb.adc.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.collectb.adc.entity.OwnershipRecord;
import com.example.collectb.adc.service.VaultItem;

import jakarta.persistence.LockModeType;

public interface OwnershipRecordRepository extends JpaRepository<OwnershipRecord, UUID> {

	@Query("select o from OwnershipRecord o where o.adcId = :adcId and o.validTo is null")
	Optional<OwnershipRecord> findOpenByAdcId(@Param("adcId") UUID adcId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select o from OwnershipRecord o where o.adcId = :adcId and o.validTo is null")
	Optional<OwnershipRecord> findOpenByAdcIdForUpdate(@Param("adcId") UUID adcId);

	List<OwnershipRecord> findByAdcIdOrderByValidFromAscCreatedAtAsc(UUID adcId);

	/** Whether the ADC is a card of a pack that has not been opened, so it may only move with the pack (PK-04). */
	@Query("""
			select count(pa) > 0 from PackAdc pa, PackRecord p
			where pa.adcId = :adcId and p.packId = pa.packId and p.status <> 'OPENED'
			""")
	boolean isInSealedPack(@Param("adcId") UUID adcId);

	/** Whether the ADC is promised to something, so only that may move it (TR-02). */
	@Query(value = "SELECT count(*) > 0 FROM card_reservation WHERE adc_id = :adcId AND status = 'ACTIVE'",
			nativeQuery = true)
	boolean isReserved(@Param("adcId") UUID adcId);

	/** The collector's open intervals with their ADCs, leaving out what is still in a sealed pack (PK-04). The id tie-break keeps pages stable. */
	@Query(value = """
			select new com.example.collectb.adc.service.VaultItem(a.adcId, o.ownershipId, a.templateId, a.brandId,
					a.serial, a.issuanceStatus, a.assetStatus, o.status, o.acquisitionType, o.validFrom)
			from OwnershipRecord o, Adc a
			where a.adcId = o.adcId and o.collectorId = :collectorId and o.validTo is null
			  and not exists (select 1 from PackAdc pa, PackRecord p
					where pa.adcId = o.adcId and p.packId = pa.packId and p.status <> 'OPENED')
			order by o.validFrom desc, o.ownershipId
			""", countQuery = """
			select count(o) from OwnershipRecord o where o.collectorId = :collectorId and o.validTo is null
			  and not exists (select 1 from PackAdc pa, PackRecord p
					where pa.adcId = o.adcId and p.packId = pa.packId and p.status <> 'OPENED')
			""")
	Page<VaultItem> findVaultItems(@Param("collectorId") UUID collectorId, Pageable pageable);
}
