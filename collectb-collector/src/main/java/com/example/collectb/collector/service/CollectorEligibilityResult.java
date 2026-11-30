package com.example.collectb.collector.service;

import java.util.UUID;

/**
 * Outcome of a collector eligibility check. Callers must handle all three cases; in particular a
 * missing collector ({@link NotFound}) is distinct from an existing but ineligible one
 * ({@link Ineligible}). The result is point-in-time: issuance flows must re-check inside their
 * own transaction.
 */
public sealed interface CollectorEligibilityResult {

	/** No collector exists for the looked-up id. */
	record NotFound(UUID lookupId) implements CollectorEligibilityResult {
	}

	/** The collector exists but may not receive an ADC; {@code reason} is the primary cause. */
	record Ineligible(UUID collectorId, IneligibilityReason reason) implements CollectorEligibilityResult {
	}

	/** The collector is active and eligible. */
	record Eligible(UUID collectorId, UUID userId) implements CollectorEligibilityResult {
	}

	enum IneligibilityReason {
		ACCOUNT_SUSPENDED,
		ACCOUNT_CLOSED,
		ACCOUNT_UNDER_REVIEW,
		ELIGIBILITY_INELIGIBLE,
		ELIGIBILITY_UNDER_REVIEW
	}
}
