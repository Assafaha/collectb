package com.example.collectb.commerce.entity;

import java.time.Instant;
import java.util.UUID;

import com.example.collectb.commerce.model.SettlementStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/** The money of a completed sale: gross (price without tax), the platform's fee and the brand's net. */
@Entity
@Table(name = "settlement_record")
public class SettlementRecord {

	@Id
	@GeneratedValue
	@Column(name = "settlement_id")
	private UUID settlementId;

	@Column(name = "transaction_id", nullable = false, updatable = false)
	private UUID transactionId;

	@Column(name = "seller_of_record", nullable = false, updatable = false)
	private String sellerOfRecord;

	@Column(nullable = false, updatable = false)
	private String provider;

	@Column(name = "provider_ref", nullable = false, updatable = false)
	private String providerRef;

	@Column(name = "gross_amount_minor", nullable = false, updatable = false)
	private long grossAmountMinor;

	@Column(name = "fee_amount_minor", nullable = false, updatable = false)
	private long feeAmountMinor;

	@Column(name = "net_amount_minor", nullable = false, updatable = false)
	private long netAmountMinor;

	@Column(nullable = false, updatable = false)
	private String currency;

	@Enumerated(EnumType.STRING)
	@Column(name = "payment_status", nullable = false)
	private SettlementStatus paymentStatus;

	@Column(name = "settled_at")
	private Instant settledAt;

	@Column(name = "refunded_at")
	private Instant refundedAt;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected SettlementRecord() {
		// JPA
	}

	/** The platform's share is the transaction's fee rate applied to the price, rounded down (in the brand's favor). */
	public static SettlementRecord settle(CommerceTransaction sale, String provider, String providerRef) {
		SettlementRecord record = new SettlementRecord();
		record.transactionId = sale.getTransactionId();
		record.sellerOfRecord = sale.getSellerOfRecord();
		record.provider = provider;
		record.providerRef = providerRef;
		record.grossAmountMinor = sale.getPriceMinor();
		record.feeAmountMinor = Math.multiplyExact(sale.getPriceMinor(), (long) sale.getPlatformFeeBps()) / 10_000;
		record.netAmountMinor = record.grossAmountMinor - record.feeAmountMinor;
		record.currency = sale.getCurrency();
		record.paymentStatus = SettlementStatus.SETTLED;
		record.settledAt = Instant.now();
		return record;
	}

	public void refunded() {
		paymentStatus = SettlementStatus.REFUNDED;
		refundedAt = Instant.now();
	}

	@PrePersist
	protected void onCreate() {
		createdAt = Instant.now();
		updatedAt = createdAt;
	}

	@PreUpdate
	protected void onUpdate() {
		updatedAt = Instant.now();
	}
}
