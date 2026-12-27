package com.example.collectb.commerce.service;

import java.util.UUID;

/** The agreed terms of a sale between two collectors. */
public record NewTrade(UUID answerId, UUID buyerCollectorId, UUID sellerCollectorId, UUID adcId, long priceMinor,
		long chargeMinor, String currency) {
}
