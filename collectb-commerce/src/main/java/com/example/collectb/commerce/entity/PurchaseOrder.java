package com.example.collectb.commerce.entity;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.example.collectb.commerce.model.OrderStatus;

/** A checkout hold and what it becomes. The price, fee rate and terms version are a snapshot and never change. */
@Entity
@Table(name = "purchase_order")
public class PurchaseOrder {

	@Id
	@Column(name = "order_id")
	private UUID orderId;

	@Column(name = "buyer_collector_id", nullable = false, updatable = false)
	private UUID buyerCollectorId;

	@Column(name = "idempotency_key", nullable = false, updatable = false)
	private String idempotencyKey;

	@Column(name = "pack_definition_id", nullable = false, updatable = false)
	private UUID packDefinitionId;

	@Column(name = "brand_id", nullable = false, updatable = false)
	private UUID brandId;

	@Column(name = "pack_id", nullable = false, updatable = false)
	private UUID packId;

	@Column(name = "price_minor", nullable = false, updatable = false)
	private long priceMinor;

	@Column(nullable = false, updatable = false)
	private String currency;

	/** Null when the brand has no contract terms yet; payment (PK-31) needs them. */
	@Column(name = "brand_terms_id", updatable = false)
	private UUID brandTermsId;

	@Column(name = "platform_fee_bps", updatable = false)
	private Integer platformFeeBps;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private OrderStatus status;

	@Column(name = "expires_at", nullable = false, updatable = false)
	private Instant expiresAt;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected PurchaseOrder() {
	}

	public PurchaseOrder(UUID orderId, UUID buyerCollectorId, String idempotencyKey, UUID packDefinitionId, UUID brandId,
			UUID packId, long priceMinor, String currency, UUID brandTermsId, Integer platformFeeBps, Instant createdAt,
			Instant expiresAt) {
		this.orderId = orderId;
		this.buyerCollectorId = buyerCollectorId;
		this.idempotencyKey = idempotencyKey;
		this.packDefinitionId = packDefinitionId;
		this.brandId = brandId;
		this.packId = packId;
		this.priceMinor = priceMinor;
		this.currency = currency;
		this.brandTermsId = brandTermsId;
		this.platformFeeBps = platformFeeBps;
		this.status = OrderStatus.HELD;
		this.createdAt = createdAt;
		this.updatedAt = createdAt;
		this.expiresAt = expiresAt;
	}

	/** Ends an open order without a sale. */
	public void end(OrderStatus outcome) {
		if (!outcome.isReleased()) {
			throw new IllegalArgumentException(outcome + " does not end a hold");
		}
		if (!status.isOpen()) {
			throw new IllegalStateException("Order " + orderId + " is " + status + " and cannot become " + outcome);
		}
		status = outcome;
		updatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	public UUID getOrderId() {
		return orderId;
	}

	public UUID getBuyerCollectorId() {
		return buyerCollectorId;
	}

	public UUID getPackDefinitionId() {
		return packDefinitionId;
	}

	public UUID getBrandId() {
		return brandId;
	}

	public UUID getPackId() {
		return packId;
	}

	public long getPriceMinor() {
		return priceMinor;
	}

	public String getCurrency() {
		return currency;
	}

	public UUID getBrandTermsId() {
		return brandTermsId;
	}

	public Integer getPlatformFeeBps() {
		return platformFeeBps;
	}

	public OrderStatus getStatus() {
		return status;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}
}
