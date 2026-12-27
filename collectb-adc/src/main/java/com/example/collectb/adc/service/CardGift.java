package com.example.collectb.adc.service;

import java.time.Instant;
import java.util.UUID;

/** A card offered to another collector. {@code status} reads EXPIRED from the moment the time is up. */
public record CardGift(UUID giftId, UUID adcId, UUID fromCollectorId, UUID toCollectorId, Status status,
		UUID templateId, long serial, Instant createdAt, Instant expiresAt, Instant endedAt) {

	public enum Status {
		OFFERED, ACCEPTED, DECLINED, CANCELLED, EXPIRED
	}
}
