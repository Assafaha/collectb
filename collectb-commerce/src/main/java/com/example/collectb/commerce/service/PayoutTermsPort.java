package com.example.collectb.commerce.service;

import java.util.Optional;
import java.util.UUID;

/** What the brand's contract says about paying it out. */
public interface PayoutTermsPort {

	/** The reserve of the version a sale was made under. */
	record Reserve(int shareBps, int days) {
	}

	/** Where a payout goes now. */
	record Payout(String currency, long minimumMinor) {
	}

	Reserve reserveOf(UUID brandId, UUID termsId);

	/** Empty when the brand has no contract terms. */
	Optional<Payout> currentPayout(UUID brandId);
}
