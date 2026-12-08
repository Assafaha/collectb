package com.example.collectb.commerce.entity;

import java.time.Instant;
import java.util.UUID;

import com.example.collectb.commerce.model.TransactionStatus;
import com.example.collectb.commerce.model.TransactionType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/** One sale. The price, fee rate and terms version are a snapshot and never change. */
@Entity
@Table(name = "transaction")
public class CommerceTransaction {

	@Id
	@GeneratedValue
	@Column(name = "transaction_id")
	private UUID transactionId;

	@Enumerated(EnumType.STRING)
	@Column(name = "transaction_type", nullable = false, updatable = false)
	private TransactionType transactionType;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private TransactionStatus status;

	@Column(name = "buyer_collector_id", nullable = false, updatable = false)
	private UUID buyerCollectorId;

	@Column(name = "brand_id", nullable = false, updatable = false)
	private UUID brandId;

	@Column(name = "pack_definition_id", nullable = false, updatable = false)
	private UUID packDefinitionId;

	@Column(name = "brand_terms_id", nullable = false, updatable = false)
	private UUID brandTermsId;

	@Column(name = "seller_of_record", nullable = false, updatable = false)
	private String sellerOfRecord;

	@Column(name = "price_minor", nullable = false, updatable = false)
	private long priceMinor;

	@Column(nullable = false, updatable = false)
	private String currency;

	@Column(name = "platform_fee_bps", nullable = false, updatable = false)
	private int platformFeeBps;

	/** Not computed yet: sales tax rules are pending counsel (PK-06). The price excludes it. */
	@Column(name = "tax_amount_minor")
	private Long taxAmountMinor;

	@Column(name = "tax_jurisdiction")
	private String taxJurisdiction;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected CommerceTransaction() {
		// JPA
	}

	public CommerceTransaction(UUID buyerCollectorId, UUID brandId, UUID packDefinitionId, UUID brandTermsId,
			String sellerOfRecord, long priceMinor, String currency, int platformFeeBps) {
		this.transactionType = TransactionType.PRIMARY_ISSUANCE;
		this.status = TransactionStatus.CREATED;
		this.buyerCollectorId = buyerCollectorId;
		this.brandId = brandId;
		this.packDefinitionId = packDefinitionId;
		this.brandTermsId = brandTermsId;
		this.sellerOfRecord = sellerOfRecord;
		this.priceMinor = priceMinor;
		this.currency = currency;
		this.platformFeeBps = platformFeeBps;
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

	/** Closed without a sale. */
	public boolean isClosed() {
		return status == TransactionStatus.FAILED || status == TransactionStatus.CANCELLED;
	}

	public void moveTo(TransactionStatus next) {
		this.status = next;
	}

	public UUID getTransactionId() {
		return transactionId;
	}

	public TransactionStatus getStatus() {
		return status;
	}

	public String getSellerOfRecord() {
		return sellerOfRecord;
	}

	public long getPriceMinor() {
		return priceMinor;
	}

	public String getCurrency() {
		return currency;
	}

	public int getPlatformFeeBps() {
		return platformFeeBps;
	}
}
