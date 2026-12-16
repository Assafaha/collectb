package com.example.collectb.pack.web;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.collectb.pack.service.PackContent;

/** Body of create and update; {@code version} is required on update only. */
public record PackRequest(String name, BigDecimal priceMinor, String currency, Instant saleStartsAt, Instant saleEndsAt,
		UUID collectionId, BigDecimal cardCount, List<Slot> slots, Long version, BigDecimal maxPerCollector) {

	public record Slot(BigDecimal itemCount, List<Option> options) {
	}

	public record Option(UUID rarityId, BigDecimal weightBp) {
	}

	PackContent toContent() {
		if (priceMinor == null) {
			throw new IllegalArgumentException("priceMinor is required");
		}
		if (cardCount == null) {
			throw new IllegalArgumentException("cardCount is required");
		}
		return new PackContent(name, whole(priceMinor, "priceMinor"), currency, saleStartsAt, saleEndsAt, collectionId,
				small(cardCount, "cardCount"), slots == null ? List.of() : slots.stream()
						.map(slot -> slot == null || slot.itemCount() == null ? null
								: new PackContent.Slot(small(slot.itemCount(), "itemCount"), options(slot.options())))
						.toList(),
				maxPerCollector == null ? null : small(maxPerCollector, "maxPerCollector"));
	}

	private static List<PackContent.Option> options(List<Option> options) {
		return options == null ? List.of() : options.stream()
				.map(o -> o == null || o.weightBp() == null ? null
						: new PackContent.Option(o.rarityId(), small(o.weightBp(), "weightBp")))
				.toList();
	}

	private static int small(BigDecimal value, String field) {
		return (int) Math.max(Integer.MIN_VALUE, Math.min(whole(value, field), Integer.MAX_VALUE));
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
