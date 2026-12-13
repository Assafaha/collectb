package com.example.collectb.pack.service;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The rules a pack's content must meet. They run when content is written and again at submit, approve and publish,
 * because templates can be retired in between. Stock is checked at publish only, and is a snapshot: checkout stays
 * authoritative. Every failure is an {@link IllegalArgumentException}.
 *
 * <p>A rarity must have at least as many published templates as cards that could all come out as it, so that no pack
 * can run short by chance and the odds are never changed to make one fit.
 */
@Component
public class PackContentValidator {

	public static final int FULL_WEIGHT = 10_000;
	private static final int MAX_SLOTS = 20;
	private static final int MAX_OPTIONS = 10;

	private final PackCatalogPolicy catalog;
	private final Set<String> allowedCurrencies;
	private final int maxPackSize;
	private final int maxPoolSize;

	public PackContentValidator(PackCatalogPolicy catalog,
			@Value("${collectb.pack.allowed-currencies:USD}") Set<String> allowedCurrencies,
			@Value("${collectb.pack.max-size:50}") int maxPackSize,
			@Value("${collectb.pack.max-pool-size:5000}") int maxPoolSize) {
		this.catalog = catalog;
		this.allowedCurrencies = allowedCurrencies;
		this.maxPackSize = maxPackSize;
		this.maxPoolSize = maxPoolSize;
	}

	public void validate(UUID brandId, PackContent content) {
		check(brandId, content);
	}

	/**
	 * The content rules plus: the sale has not already ended and every slot could be filled right now.
	 *
	 * @return the templates to freeze, by rarity
	 */
	public Map<UUID, List<UUID>> validateForPublish(UUID brandId, PackContent content) {
		if (content.saleEndsAt() != null && !content.saleEndsAt().isAfter(Instant.now())) {
			throw new IllegalArgumentException("sale end is in the past");
		}
		Map<UUID, List<UUID>> pools = check(brandId, content);
		var all = pools.values().stream().flatMap(List::stream).toList();
		if (all.size() > maxPoolSize) {
			throw new IllegalArgumentException("a pack draws from at most " + maxPoolSize + " templates");
		}
		Set<UUID> inStock = catalog.withFreeSerial(all);
		Map<UUID, String> names = catalog.rarities(brandId);
		demand(content).forEach((rarityId, needed) -> {
			long available = pools.get(rarityId).stream().filter(inStock::contains).count();
			if (available < needed) {
				throw new IllegalArgumentException("the pack cannot be filled: " + names.get(rarityId) + " needs "
						+ needed + " templates with stock, has " + available);
			}
		});
		return pools;
	}

	/** Cards that could all come out as each rarity. */
	static Map<UUID, Integer> demand(PackContent content) {
		Map<UUID, Integer> demand = new LinkedHashMap<>();
		content.slots().forEach(slot -> slot.options()
				.forEach(option -> demand.merge(option.rarityId(), slot.itemCount(), Integer::sum)));
		return demand;
	}

	private Map<UUID, List<UUID>> check(UUID brandId, PackContent content) {
		if (content.currency() == null || !allowedCurrencies.contains(content.currency().toUpperCase(Locale.ROOT))
				|| !content.currency().equals(content.currency().toUpperCase(Locale.ROOT))) {
			throw new IllegalArgumentException("currency must be one of " + allowedCurrencies);
		}
		if (content.collectionId() == null || !catalog.isSetOnSale(brandId, content.collectionId())) {
			throw new IllegalArgumentException("the collection set is not available");
		}
		if (content.slots() == null || content.slots().isEmpty() || content.slots().size() > MAX_SLOTS) {
			throw new IllegalArgumentException("a pack needs between 1 and " + MAX_SLOTS + " slots");
		}
		Map<UUID, String> names = catalog.rarities(brandId);
		Map<UUID, Integer> used = new HashMap<>();
		long cards = 0;
		for (PackContent.Slot slot : content.slots()) {
			if (slot == null || slot.itemCount() < 1 || slot.itemCount() > maxPackSize) {
				throw new IllegalArgumentException("every slot needs 1 to " + maxPackSize + " cards");
			}
			if (slot.options() == null || slot.options().isEmpty() || slot.options().size() > MAX_OPTIONS) {
				throw new IllegalArgumentException("every slot needs 1 to " + MAX_OPTIONS + " rarities");
			}
			Set<UUID> inSlot = new HashSet<>();
			long weights = 0;
			for (PackContent.Option option : slot.options()) {
				if (option == null || !names.containsKey(option.rarityId())) {
					throw new IllegalArgumentException("a slot names a rarity that is not available");
				}
				if (!inSlot.add(option.rarityId())) {
					throw new IllegalArgumentException("a rarity may appear only once in a slot");
				}
				if (option.weightBp() < 1 || option.weightBp() > FULL_WEIGHT) {
					throw new IllegalArgumentException("every rarity in a slot needs odds above 0% and up to 100%");
				}
				weights += option.weightBp();
				used.put(option.rarityId(), 0);
			}
			if (weights != FULL_WEIGHT) {
				throw new IllegalArgumentException("the odds of every slot must add up to 100%");
			}
			cards += slot.itemCount();
		}
		if (cards > maxPackSize) {
			throw new IllegalArgumentException("a pack holds at most " + maxPackSize + " cards");
		}
		if (content.cardCount() != cards) {
			throw new IllegalArgumentException("the slots hold " + cards + " cards, not " + content.cardCount());
		}
		Map<UUID, List<UUID>> pools = catalog.publishedPools(content.collectionId(), used.keySet());
		demand(content).forEach((rarityId, needed) -> {
			int available = pools.getOrDefault(rarityId, List.of()).size();
			if (available < needed) {
				throw new IllegalArgumentException("the set has not enough published " + names.get(rarityId)
						+ " cards: needs " + needed + ", has " + available);
			}
		});
		return pools;
	}
}
