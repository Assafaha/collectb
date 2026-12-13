package com.example.collectb.commerce.service;

import java.util.UUID;

/**
 * Looks again, before money is taken, at everything that could have changed since the hold. Implemented in the Platform
 * API. A retired pack definition and a closed sale window do not end a hold, so they are not checked.
 */
public interface CheckoutRecheckPort {

	/**
	 * @throws PurchaseNotAllowedException do not take the money
	 * @throws PurchaseCheckUnavailableException it cannot be told now
	 */
	void requireStillSellable(UUID orderId, UUID packId, UUID buyerCollectorId, UUID brandId, UUID packDefinitionId);
}
