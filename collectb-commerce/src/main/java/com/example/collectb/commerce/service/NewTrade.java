package com.example.collectb.commerce.service;

import java.util.UUID;

/**
 * The agreed terms of a sale between two collectors.
 *
 * @param tradeId chosen by the caller, who has reserved the card under it
 */
public record NewTrade(UUID tradeId, UUID answerId, UUID buyerCollectorId, UUID sellerCollectorId, UUID adcId,
		long priceMinor, long chargeMinor, String currency) {
}
