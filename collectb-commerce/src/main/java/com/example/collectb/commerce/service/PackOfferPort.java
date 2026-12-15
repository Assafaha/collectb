package com.example.collectb.commerce.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What checkout needs from a pack definition. Implemented in the Platform API over the pack module. */
public interface PackOfferPort {

	record Option(UUID rarityId, int weightBp) {
	}

	record Slot(UUID packSlotId, int itemCount, List<Option> options) {
	}

	/**
	 * {@code pools}: the templates that can be drawn, by rarity. {@code maxPerCollector}: the pack's own purchase
	 * limit, or null.
	 */
	record Offer(UUID brandId, long priceMinor, String currency, List<Slot> slots, Map<UUID, List<UUID>> pools,
			Integer maxPerCollector) {
	}

	/**
	 * Keeps the definition from being retired until the caller's transaction ends.
	 *
	 * @throws PackNotOfferableException it is not on sale
	 * @throws PackSoldOutException a slot cannot be filled
	 */
	Offer lockOffer(UUID packDefinitionId);
}
