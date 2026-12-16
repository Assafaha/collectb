package com.example.collectb.commerce.service;

import java.util.UUID;

/**
 * Where a payment provider's fraud screening result decides a sale, asked after authorization and before the money is
 * taken. A refusal voids the authorization and releases the hold. No adapter exists yet: the mock provider screens
 * nothing, so without one every payment passes. The production provider (PK-61) supplies it and must make the
 * bean mandatory in production (PK-61 to add the startup guard). It runs inside the order's transaction, so it must be
 * quick; an exception counts as a refusal.
 */
public interface PaymentScreeningPort {

	/** False: do not take this money. */
	boolean allows(UUID orderId, UUID buyerCollectorId, UUID attemptId);
}
