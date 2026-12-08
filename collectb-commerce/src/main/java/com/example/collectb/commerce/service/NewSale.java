package com.example.collectb.commerce.service;

import java.util.UUID;

/**
 * What is being bought and on which terms. The terms version and fee rate are required: a brand without a contract
 * cannot sell.
 */
public record NewSale(UUID buyerCollectorId, UUID brandId, UUID packDefinitionId, UUID brandTermsId, long priceMinor,
		String currency, int platformFeeBps) {
}
