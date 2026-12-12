package com.example.collectb.pack.web;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.collectb.pack.service.PackContent;

/** Body of create and update; {@code version} is required on update only. */
public record PackRequest(String name, BigDecimal priceMinor, String currency, Instant saleStartsAt, Instant saleEndsAt,
		List<Slot> slots, Long version) {

	public record Slot(String rarity, BigDecimal itemCount, List<UUID> templateIds) {
	}

	PackContent toContent() {
		if (priceMinor == null) {
			throw new IllegalArgumentException("priceMinor is required");
		}
		return new PackContent(name, whole(priceMinor, "priceMinor"), currency, saleStartsAt, saleEndsAt,
				slots == null ? List.of() : slots.stream()
						.map(slot -> slot == null || slot.itemCount() == null ? null
								: new PackContent.Slot(slot.rarity(),
										(int) Math.min(whole(slot.itemCount(), "itemCount"), Integer.MAX_VALUE), slot.templateIds()))
						.toList());
	}

	/** A fraction is refused, never truncated: 4.99 must not become a price of 4 cents. */
	private static long whole(BigDecimal value, String field) {
		try {
			return value.longValueExact();
		}
		catch (ArithmeticException ex) {
			throw new IllegalArgumentException(field + " must be a whole number");
		}
	}
}
