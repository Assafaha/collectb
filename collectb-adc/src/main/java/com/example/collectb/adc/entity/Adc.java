package com.example.collectb.adc.entity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.example.collectb.adc.model.AdcStateField;
import com.example.collectb.adc.model.AdcTransitionException;
import com.example.collectb.adc.model.AssetStatus;
import com.example.collectb.adc.model.IssuanceStatus;
import com.example.collectb.adc.model.MintStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * An issued Authenticated Digital Collectible. Its state is three orthogonal fields (decision D-02) changed only
 * through the guard methods below, which reject any move that is not an allowed edge or that breaks a cross-field
 * rule, leaving the ADC unchanged. The database CHECK constraints in 008-adc.xml are the backstop. References to
 * other contexts are plain ids; beneficial ownership is held elsewhere (A-09), not here.
 */
@Entity
@Table(name = "adc")
public class Adc {

	/** Matches the width of {@code adc.failure_reason}. */
	public static final int MAX_FAILURE_REASON_LENGTH = 1000;

	@Id
	@GeneratedValue
	@Column(name = "adc_id")
	private UUID adcId;

	@Column(name = "template_id", nullable = false, updatable = false)
	private UUID templateId;

	@Column(name = "brand_id", nullable = false, updatable = false)
	private UUID brandId;

	@Column(name = "initial_collector_id", nullable = false, updatable = false)
	private UUID initialCollectorId;

	@Column(name = "serial", nullable = false, updatable = false)
	private long serial;

	@Enumerated(EnumType.STRING)
	@Column(name = "issuance_status", nullable = false)
	private IssuanceStatus issuanceStatus;

	@Enumerated(EnumType.STRING)
	@Column(name = "mint_status", nullable = false)
	private MintStatus mintStatus;

	@Enumerated(EnumType.STRING)
	@Column(name = "asset_status", nullable = false)
	private AssetStatus assetStatus;

	@Column(name = "failure_reason")
	private String failureReason;

	@Column(name = "issued_at")
	private Instant issuedAt;

	@Version
	@Column(name = "version", nullable = false)
	private long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected Adc() {
	}

	private Adc(UUID templateId, UUID brandId, UUID initialCollectorId, long serial) {
		this.templateId = templateId;
		this.brandId = brandId;
		this.initialCollectorId = initialCollectorId;
		this.serial = serial;
		this.issuanceStatus = IssuanceStatus.PENDING_ISSUANCE;
		this.mintStatus = MintStatus.NOT_SUBMITTED;
		this.assetStatus = AssetStatus.ACTIVE;
	}

	/** A new ADC for an issuance that has just been requested: pending, nothing submitted, active. */
	public static Adc pending(UUID templateId, UUID brandId, UUID initialCollectorId, long serial) {
		if (serial <= 0) {
			throw new IllegalArgumentException("serial must be positive");
		}
		return new Adc(templateId, brandId, initialCollectorId, serial);
	}

	@PrePersist
	protected void onCreate() {
		Instant now = Instant.now();
		createdAt = now;
		updatedAt = now;
	}

	@PreUpdate
	protected void onUpdate() {
		updatedAt = Instant.now();
	}

	/**
	 * Moves the issuance status. {@code ISSUED} needs a confirmed mint and stamps {@code issuedAt};
	 * {@code ISSUANCE_FAILED} needs a reason and no token in flight; {@code CANCELLED} needs no token in flight
	 * (decision D-01: cancelling releases the serial); retrying from {@code ISSUANCE_FAILED} clears the reason.
	 */
	public void transitionIssuance(IssuanceStatus to, String reason) {
		Objects.requireNonNull(to, "to");
		if (!issuanceStatus.canTransitionTo(to)) {
			throw new AdcTransitionException(AdcStateField.ISSUANCE, issuanceStatus, to, "not an allowed transition");
		}
		switch (to) {
			case ISSUED -> {
				if (mintStatus != MintStatus.CONFIRMED) {
					throw new AdcTransitionException(AdcStateField.ISSUANCE, issuanceStatus, to,
							"requires mint_status CONFIRMED (is " + mintStatus + ")");
				}
				issuedAt = Instant.now();
			}
			case ISSUANCE_FAILED -> {
				requireNoTokenInFlight(to);
				if (reason == null || reason.isBlank()) {
					throw new AdcTransitionException(AdcStateField.ISSUANCE, issuanceStatus, to, "a failure reason is required");
				}
				if (reason.trim().length() > MAX_FAILURE_REASON_LENGTH) {
					throw new AdcTransitionException(AdcStateField.ISSUANCE, issuanceStatus, to,
							"the failure reason must be at most " + MAX_FAILURE_REASON_LENGTH + " characters");
				}
				failureReason = reason.trim();
			}
			case CANCELLED -> requireNoTokenInFlight(to);
			case PENDING_ISSUANCE -> failureReason = null;
		}
		issuanceStatus = to;
	}

	/** Moves the mint status; only while the issuance is still {@code PENDING_ISSUANCE}. */
	public void transitionMint(MintStatus to) {
		Objects.requireNonNull(to, "to");
		if (issuanceStatus != IssuanceStatus.PENDING_ISSUANCE) {
			throw new AdcTransitionException(AdcStateField.MINT, mintStatus, to,
					"requires issuance_status PENDING_ISSUANCE (is " + issuanceStatus + ")");
		}
		if (!mintStatus.canTransitionTo(to)) {
			throw new AdcTransitionException(AdcStateField.MINT, mintStatus, to, "not an allowed transition");
		}
		mintStatus = to;
	}

	/** Moves the asset status; only once the issuance is {@code ISSUED}. */
	public void transitionAsset(AssetStatus to) {
		Objects.requireNonNull(to, "to");
		if (issuanceStatus != IssuanceStatus.ISSUED) {
			throw new AdcTransitionException(AdcStateField.ASSET, assetStatus, to,
					"requires issuance_status ISSUED (is " + issuanceStatus + ")");
		}
		if (!assetStatus.canTransitionTo(to)) {
			throw new AdcTransitionException(AdcStateField.ASSET, assetStatus, to, "not an allowed transition");
		}
		assetStatus = to;
	}

	private void requireNoTokenInFlight(IssuanceStatus to) {
		if (mintStatus != MintStatus.NOT_SUBMITTED && mintStatus != MintStatus.FAILED) {
			throw new AdcTransitionException(AdcStateField.ISSUANCE, issuanceStatus, to,
					"requires mint_status NOT_SUBMITTED or FAILED (is " + mintStatus + ")");
		}
	}

	public UUID getAdcId() {
		return adcId;
	}

	public UUID getTemplateId() {
		return templateId;
	}

	public UUID getBrandId() {
		return brandId;
	}

	public UUID getInitialCollectorId() {
		return initialCollectorId;
	}

	public long getSerial() {
		return serial;
	}

	public IssuanceStatus getIssuanceStatus() {
		return issuanceStatus;
	}

	public MintStatus getMintStatus() {
		return mintStatus;
	}

	public AssetStatus getAssetStatus() {
		return assetStatus;
	}

	public String getFailureReason() {
		return failureReason;
	}

	public Instant getIssuedAt() {
		return issuedAt;
	}

	public long getVersion() {
		return version;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}
}
