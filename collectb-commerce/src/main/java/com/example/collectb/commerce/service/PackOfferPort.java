package com.example.collectb.commerce.service;

import java.util.List;
import java.util.UUID;

/** What checkout needs from a pack definition. Implemented in the Platform API over the pack module. */
public interface PackOfferPort {

	record Slot(UUID packSlotId, int itemCount, List<UUID> templateIds) {
	}

	record Offer(UUID brandId, long priceMinor, String currency, List<Slot> slots) {
	}

	/**
	 * Keeps the definition from being retired until the caller's transaction ends.
	 *
	 * @throws PackNotOfferableException it is not on sale
	 * @throws PackSoldOutException a slot cannot be filled
	 */
	Offer lockOffer(UUID packDefinitionId);
}
