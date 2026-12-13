package com.example.collectb.commerce.service;

import java.time.Instant;
import java.util.UUID;

/** The part of a brand's terms a hold snapshots. Implemented in the Platform API over the brand module. */
public interface CheckoutTermsPort {

	/** `termsId` and `platformFeeBps` are null when the brand has no contract; the hold duration always has a value. */
	record Terms(UUID termsId, Integer platformFeeBps, int holdMinutes) {
	}

	Terms termsAt(UUID brandId, Instant at);
}
