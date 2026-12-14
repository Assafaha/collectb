package com.example.collectb.commerce.model;

import java.time.Instant;
import java.util.UUID;

/** A payout marked as made. With the mock provider no money moves. */
public record PayoutBatch(UUID batchId, UUID brandId, String currency, long amountMinor, int entries, Instant paidAt) {
}
