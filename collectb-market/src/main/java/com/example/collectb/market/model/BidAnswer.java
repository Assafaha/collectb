package com.example.collectb.market.model;

import java.time.Instant;
import java.util.UUID;

/**
 * An owner's answer: one exact card for one price.
 *
 * @param chargeMinor what the payment provider's charge takes from the price; agreed when the answer was given
 */
public record BidAnswer(UUID answerId, UUID bidId, UUID sellerCollectorId, UUID adcId, UUID templateId, long serial,
		long priceMinor, long chargeMinor, String currency, Status status, Instant createdAt, Instant endedAt) {

	public enum Status {
		OFFERED, CHOSEN, WITHDRAWN, CLOSED
	}

	public long proceedsMinor() {
		return priceMinor - chargeMinor;
	}
}
