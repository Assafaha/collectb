package com.example.collectb.pack.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The editable content of a pack definition. Slots are ordered by their position in the list. */
public record PackContent(String name, long priceMinor, String currency, Instant saleStartsAt, Instant saleEndsAt,
		UUID collectionId, int cardCount, List<Slot> slots, Integer maxPerCollector) {

	/** With the platform's default purchase limit. */
	public PackContent(String name, long priceMinor, String currency, Instant saleStartsAt, Instant saleEndsAt,
			UUID collectionId, int cardCount, List<Slot> slots) {
		this(name, priceMinor, currency, saleStartsAt, saleEndsAt, collectionId, cardCount, slots, null);
	}

	public record Slot(int itemCount, List<Option> options) {
	}

	/** {@code weightBp} is the chance in basis points; a slot's options add up to 10000. */
	public record Option(UUID rarityId, int weightBp) {
	}
}
