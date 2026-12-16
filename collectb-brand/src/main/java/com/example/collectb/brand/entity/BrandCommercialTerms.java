package com.example.collectb.brand.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import com.example.collectb.brand.model.PayoutSchedule;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * One version of a brand's commercial terms, in force from {@code effectiveFrom} until the next version takes over.
 * Versions are only ever added: a past sale must keep the terms it was made under.
 */
@Entity
@Immutable
@Table(name = "brand_commercial_terms")
public class BrandCommercialTerms {

	@Id
	@GeneratedValue
	@Column(name = "terms_id")
	private UUID termsId;

	@Column(name = "brand_id", nullable = false)
	private UUID brandId;

	@Column(name = "effective_from", nullable = false)
	private Instant effectiveFrom;

	@Column(name = "hold_minutes", nullable = false)
	private int holdMinutes;

	/** The platform's share of gross, in basis points (250 = 2.5%). */
	@Column(name = "platform_fee_bps", nullable = false)
	private int platformFeeBps;

	@Enumerated(EnumType.STRING)
	@Column(name = "payout_schedule", nullable = false)
	private PayoutSchedule payoutSchedule;

	@Column(name = "payout_currency", nullable = false)
	private String payoutCurrency;

	@Column(name = "minimum_payout_minor", nullable = false)
	private long minimumPayoutMinor;

	@Column(name = "reserve_days", nullable = false)
	private int reserveDays;

	/** The share of net held back for {@code reserveDays}, in basis points. */
	@Column(name = "reserve_bps", nullable = false)
	private int reserveBps;

	@Column(name = "created_by_user_id", nullable = false)
	private UUID createdByUserId;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	protected BrandCommercialTerms() {
		// JPA
	}

	public BrandCommercialTerms(UUID brandId, Instant effectiveFrom, int holdMinutes, int platformFeeBps,
			PayoutSchedule payoutSchedule, String payoutCurrency, long minimumPayoutMinor, int reserveDays,
			int reserveBps, UUID createdByUserId) {
		this.brandId = brandId;
		this.effectiveFrom = effectiveFrom;
		this.holdMinutes = holdMinutes;
		this.platformFeeBps = platformFeeBps;
		this.payoutSchedule = payoutSchedule;
		this.payoutCurrency = payoutCurrency;
		this.minimumPayoutMinor = minimumPayoutMinor;
		this.reserveDays = reserveDays;
		this.reserveBps = reserveBps;
		this.createdByUserId = createdByUserId;
	}

	@PrePersist
	protected void onCreate() {
		this.createdAt = Instant.now();
	}

	public UUID getTermsId() {
		return termsId;
	}

	public UUID getBrandId() {
		return brandId;
	}

	public Instant getEffectiveFrom() {
		return effectiveFrom;
	}

	public int getHoldMinutes() {
		return holdMinutes;
	}

	public int getPlatformFeeBps() {
		return platformFeeBps;
	}

	public PayoutSchedule getPayoutSchedule() {
		return payoutSchedule;
	}

	public String getPayoutCurrency() {
		return payoutCurrency;
	}

	public long getMinimumPayoutMinor() {
		return minimumPayoutMinor;
	}

	public int getReserveBps() {
		return reserveBps;
	}

	public int getReserveDays() {
		return reserveDays;
	}
}
