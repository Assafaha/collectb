package com.example.collectb.commerce.model;

import java.time.Instant;
import java.util.UUID;

/**
 * One sale of one card between two collectors, and its payment.
 *
 * @param answerId   the agreed answer it came from
 * @param payment    null until the buyer pays
 * @param capturing  the provider has been asked to take the money
 */
public record TradeOrder(UUID tradeId, UUID answerId, UUID buyerCollectorId, UUID sellerCollectorId, UUID adcId,
		long priceMinor, long chargeMinor, String currency, Status status, UUID attemptId, String provider,
		String providerRef, AttemptStatus payment, Instant expiresAt, Instant capturing, Instant completedAt,
		Instant updatedAt) {

	public enum Status {
		RESERVED, PAYMENT_PENDING, PAID, COMPLETED, EXPIRED, FAILED, CANCELLED, REFUND_PENDING, REFUNDED;

		/** Not paid yet, and it may still be. */
		public boolean isOpen() {
			return this == RESERVED || this == PAYMENT_PENDING;
		}

		/** Ended without a sale; any money must go back. */
		public boolean isReleased() {
			return this == EXPIRED || this == FAILED || this == CANCELLED;
		}
	}
}
