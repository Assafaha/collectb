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

	@Column(name = "transaction_id")
	private UUID transactionId;

	@Column(name = "capture_requested_at")
	private Instant captureRequestedAt;

	@Column(name = "paid_at")
	private Instant paidAt;

	@Column(name = "fill_attempts", nullable = false)
	private int fillAttempts;

	@Column(name = "fill_blocked_reason")
	private String fillBlockedReason;

	/** Written by the recovery job only, so that it takes its turns in order. */
	@Column(name = "last_recovery_at", insertable = false, updatable = false)
	private Instant lastRecoveryAt;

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
		if (captureRequestedAt != null && outcome != OrderStatus.FAILED) {
			throw new IllegalStateException("Order " + orderId + " has a capture in flight and cannot become " + outcome);
		}
		status = outcome;
		touch();
	}

	/** A sale was opened for it; the provider has not been asked yet, or has not answered. */
	public void paymentStarted(UUID sale) {
		require(status == OrderStatus.HELD, "start a payment");
		transactionId = sale;
		status = OrderStatus.PAYMENT_PENDING;
		touch();
	}

	/** Recorded before the provider is asked to take the money. */
	public void captureRequested() {
		require(status == OrderStatus.PAYMENT_PENDING, "capture");
		captureRequestedAt = now();
		touch();
	}

	/** The provider confirmed the money. From here the pack is owed to the buyer. */
	public void paid() {
		require(status.isOpen(), "be paid");
		status = OrderStatus.PAID;
		paidAt = now();
		touch();
	}

	public void fulfilled() {
		require(status == OrderStatus.PAID, "be fulfilled");
		status = OrderStatus.FULFILLED;
		touch();
	}

	public void refundRequested() {
		require(status == OrderStatus.FULFILLED, "be refunded");
		status = OrderStatus.REFUND_PENDING;
		touch();
	}

	/** Paid, but nothing can ever be delivered. */
	public void refundUnfilled() {
		require(status == OrderStatus.PAID, "give up filling");
		status = OrderStatus.REFUND_PENDING;
		touch();
	}

	public void refunded() {
		require(status == OrderStatus.REFUND_PENDING, "complete a refund");
		status = OrderStatus.REFUNDED;
		touch();
	}

	/** Counts a failed fill. Only a failure that retrying cannot cure stops the retries. */
	public void fillFailed(String reason, boolean block) {
		require(status == OrderStatus.PAID, "fail to fill");
		fillAttempts++;
		if (block) {
			fillBlockedReason = reason;
		}
		touch();
	}

	private void require(boolean allowed, String action) {
		if (!allowed) {
			throw new IllegalStateException("Order " + orderId + " is " + status + " and cannot " + action);
		}
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	private void touch() {
		updatedAt = now();
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}

	public UUID getTransactionId() {
		return transactionId;
	}

	public Instant getCaptureRequestedAt() {
		return captureRequestedAt;
	}

	public int getFillAttempts() {
		return fillAttempts;
	}

	public String getFillBlockedReason() {
		return fillBlockedReason;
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
