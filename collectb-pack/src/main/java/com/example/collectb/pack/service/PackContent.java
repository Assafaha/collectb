package com.example.collectb.pack.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The editable content of a pack definition. Slots are ordered by their position in the list. */
public record PackContent(String name, long priceMinor, String currency, Instant saleStartsAt, Instant saleEndsAt,
		List<Slot> slots) {

	public record Slot(String rarity, int itemCount, List<UUID> templateIds) {
	}
}
