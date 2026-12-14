package com.example.collectb.commerce.model;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A brand's payout ledger. It names sales and amounts, never the buyer, the order or the pack (PK-04: brands see sales
 * counts only).
 */
public record PayoutLedger(List<Totals> totals, List<Entry> entries, int page, int size, long totalEntries) {

	/** Sums of the entries in one currency, by where they stand. */
	public record Totals(String currency, long pendingMinor, long heldMinor, long availableMinor, long paidMinor) {
	}

	/**
	 * One ledger row. {@code status} is PENDING (reserve not due), HELD (due, but the sale is not settled for good),
	 * AVAILABLE or PAID.
	 */
	public record Entry(UUID transactionId, UUID packDefinitionId, Instant soldAt, long grossMinor, long feeMinor,
			long netMinor, String currency, String type, String portion, long amountMinor, Instant availableAt,
			String status, UUID batchId) {
	}
}
