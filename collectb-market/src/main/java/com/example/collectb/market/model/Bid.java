package com.example.collectb.market.model;

import java.time.Instant;
import java.util.UUID;

/** A price a collector would pay for any copy of a card. {@code tradeId} is the sale it led to, while one stands. */
public record Bid(UUID bidId, UUID buyerCollectorId, UUID templateId, long priceMinor, String currency, Status status,
		UUID tradeId, Instant createdAt, Instant expiresAt, Instant endedAt) {

	/** CONFIRMED: an answer is chosen and its sale is under way. It returns to OPEN or EXPIRED if that sale fails. */
	public enum Status {
		OPEN, CONFIRMED, COMPLETED, WITHDRAWN, EXPIRED
	}
}
