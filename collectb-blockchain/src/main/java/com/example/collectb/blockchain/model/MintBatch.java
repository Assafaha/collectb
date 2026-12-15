package com.example.collectb.blockchain.model;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** The tokens of one sealed pack, submitted and retried as a whole (PK-01/PK-03: one mint batch per pack). */
public record MintBatch(List<MintItem> items) {

	public MintBatch {
		items = List.copyOf(Objects.requireNonNull(items, "items"));
		if (items.isEmpty()) {
			throw new IllegalArgumentException("a batch has at least one item");
		}
		if (items.size() > 500) {
			throw new IllegalArgumentException("a batch has at most 500 items");
		}
		Set<UUID> seen = new HashSet<>();
		for (MintItem item : items) {
			if (!seen.add(item.adcId())) {
				throw new IllegalArgumentException("an ADC appears twice in the batch");
			}
		}
	}
}
