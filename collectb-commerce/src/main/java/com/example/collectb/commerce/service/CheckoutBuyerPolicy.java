package com.example.collectb.commerce.service;

import java.util.UUID;

/** Who may buy. Implemented in the Platform API over the collector module. */
public interface CheckoutBuyerPolicy {

	/** @throws BuyerNotEligibleException unknown, suspended, closed or ineligible collector */
	void requireEligible(UUID collectorId);
}
