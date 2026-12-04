package com.example.collectb.adc.entity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.example.collectb.adc.model.AcquisitionType;
import com.example.collectb.adc.model.OwnershipStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * One ownership interval of an ADC. The ledger is append-only: the only change an interval ever allows is being
 * closed once ({@link #close}); who owned it, since when and how are never overwritten.
 */
@Entity
@Table(name = "ownership_record")
public class OwnershipRecord {

	@Id
	@GeneratedValue
	@Column(name = "ownership_id")
	private UUID ownershipId;

	@Column(name = "adc_id", nullable = false, updatable = false)
	private UUID adcId;

	@Column(name = "collector_id", nullable = false, updatable = false)
	private UUID collectorId;

	@Column(name = "wallet_id", updatable = false)
	private UUID walletId;

	@Enumerated(EnumType.STRING)
	@Column(name = "acquisition_type", nullable = false, updatable = false)
	private AcquisitionType acquisitionType;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private OwnershipStatus status;

	@Column(name = "valid_from", nullable = false, updatable = false)
	private Instant validFrom;

	@Column(name = "valid_to")
	private Instant validTo;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected OwnershipRecord() {
	}

	private OwnershipRecord(UUID adcId, UUID collectorId, UUID walletId, AcquisitionType acquisitionType,
			Instant validFrom) {
		this.adcId = Objects.requireNonNull(adcId, "adcId");
		this.collectorId = Objects.requireNonNull(collectorId, "collectorId");
		this.walletId = walletId;
		this.acquisitionType = Objects.requireNonNull(acquisitionType, "acquisitionType");
		this.validFrom = Objects.requireNonNull(validFrom, "validFrom");
		this.status = OwnershipStatus.ACTIVE;
	}

	/** A new open interval. */
	public static OwnershipRecord open(UUID adcId, UUID collectorId, UUID walletId, AcquisitionType acquisitionType,
			Instant validFrom) {
		return new OwnershipRecord(adcId, collectorId, walletId, acquisitionType, validFrom);
	}

	@PrePersist
	protected void onCreate() {
		createdAt = Instant.now();
	}

	/** Closes this open interval with a terminal status. An already closed interval cannot be closed again. */
	public void close(OwnershipStatus closedAs, Instant at) {
		if (closedAs == null || closedAs.isOpen()) {
			throw new IllegalArgumentException("an interval can only be closed as TRANSFERRED, REVOKED or RECOVERED");
		}
		if (validTo != null) {
			throw new IllegalStateException("Ownership interval " + ownershipId + " is already closed");
		}
		Objects.requireNonNull(at, "at");
		if (at.isBefore(validFrom)) {
			throw new IllegalArgumentException("validTo must not be before validFrom");
		}
		this.status = closedAs;
		this.validTo = at;
	}

	public boolean isOpen() {
		return validTo == null;
	}

	public UUID getOwnershipId() {
		return ownershipId;
	}

	public UUID getAdcId() {
		return adcId;
	}

	public UUID getCollectorId() {
		return collectorId;
	}

	public UUID getWalletId() {
		return walletId;
	}

	public AcquisitionType getAcquisitionType() {
		return acquisitionType;
	}

	public OwnershipStatus getStatus() {
		return status;
	}

	public Instant getValidFrom() {
		return validFrom;
	}

	public Instant getValidTo() {
		return validTo;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}
}
