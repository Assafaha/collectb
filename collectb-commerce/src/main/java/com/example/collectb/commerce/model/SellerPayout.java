package com.example.collectb.commerce.model;

import java.time.Instant;
import java.util.UUID;

/** Money a collector took out of their card sales, all of what was available then. */
public record SellerPayout(UUID payoutId, long amountMinor, String currency, Instant createdAt) {
}
