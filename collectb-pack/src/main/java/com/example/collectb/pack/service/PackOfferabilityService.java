package com.example.collectb.pack.service;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.pack.entity.PackDefinition;
import com.example.collectb.pack.entity.PackSlot;
import com.example.collectb.pack.entity.PackSlotRarity;
import com.example.collectb.pack.entity.PackTemplate;
import com.example.collectb.pack.model.PackDefinitionStatus;
import com.example.collectb.pack.repository.PackDefinitionRepository;
import com.example.collectb.pack.repository.PackSlotRepository;
import com.example.collectb.pack.repository.PackSlotRarityRepository;
import com.example.collectb.pack.repository.PackTemplateRepository;

/**
 * Whether a pack can be offered to collectors now: published, inside its sale window, its brand licensed, its set still
 * published, and every rarity with enough frozen templates that are published and have a free serial (held serials are
 * not free) for all the cards that could come out as it. There is no fallback: odds are never changed to keep a pack on
 * sale. A retired template just leaves the draw while enough others remain.
 *
 * <p>Internal, with no authorization of its own: it is for checkout and the collector offer list, which decide who may
 * ask. The answer is advisory, because stock moves; creating a hold is the authoritative check.
 */
@Service
public class PackOfferabilityService {

	public enum Offerability {
		OFFERABLE,
		/** No such pack, or it is not in the PUBLISHED state. */
		NOT_PUBLISHED,
		OUTSIDE_SALE_WINDOW,
		BRAND_INACTIVE,
		/** The pack's collection set is no longer published. */
		TEMPLATE_UNAVAILABLE,
		/** A rarity has fewer templates with stock than the cards that could come out as it. */
		SOLD_OUT
	}

	private final PackDefinitionRepository definitions;
	private final PackSlotRepository slots;
	private final PackSlotRarityRepository odds;
	private final PackTemplateRepository members;
	private final PackCatalogPolicy catalog;
	private final PackBrandPolicy brandPolicy;

	public PackOfferabilityService(PackDefinitionRepository definitions, PackSlotRepository slots,
			PackSlotRarityRepository odds, PackTemplateRepository members, PackCatalogPolicy catalog,
			PackBrandPolicy brandPolicy) {
		this.definitions = definitions;
		this.slots = slots;
		this.odds = odds;
		this.members = members;
		this.catalog = catalog;
		this.brandPolicy = brandPolicy;
	}

	@Transactional(readOnly = true)
	public Offerability evaluate(UUID packDefinitionId) {
		return definitions.findById(packDefinitionId).map(this::evaluate).orElse(Offerability.NOT_PUBLISHED);
	}

	/** What a checkout needs, read while the definition is locked. */
	public record LockedOffer(Offerability offerability, UUID brandId, long priceMinor, String currency,
			List<OfferSlot> slots, Map<UUID, List<UUID>> pools, Integer maxPerCollector) {
	}

	/** In slot order. */
	public record OfferSlot(UUID packSlotId, int itemCount, List<OfferOption> options) {
	}

	public record OfferOption(UUID rarityId, int weightBp) {
	}

	/**
	 * For checkout: keeps the definition from being retired until the caller's transaction ends, then evaluates it.
	 * Price, slots and pools are only filled when the pack is offerable.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public LockedOffer lockOffer(UUID packDefinitionId) {
		// lock first, then load: the load must see a retire that committed while this waited
		definitions.lockForShare(packDefinitionId);
		PackDefinition pack = definitions.findById(packDefinitionId).orElse(null);
		Check check = pack == null ? new Check(Offerability.NOT_PUBLISHED) : check(pack);
		if (check.offerability() != Offerability.OFFERABLE) {
			return new LockedOffer(check.offerability(), null, 0, null, List.of(), Map.of(), null);
		}
		return new LockedOffer(check.offerability(), pack.getBrandId(), pack.getPriceMinor(), pack.getCurrency(),
				check.slots(), check.pools(), pack.getMaxPerCollector());
	}

	/** Whether the pack's set is still published and released, for the checks before payment is taken. */
	@Transactional(readOnly = true)
	public boolean isSetAvailable(UUID packDefinitionId) {
		return definitions.findById(packDefinitionId)
				.filter(pack -> catalog.isSetReleased(pack.getBrandId(), pack.getCollectionId())).isPresent();
	}

	/** Ids of the published packs that can be offered now, newest first; no entity leaves the module. */
	@Transactional(readOnly = true)
	public List<UUID> listOfferable() {
		return definitions.findByStatusOrderByCreatedAtDesc(PackDefinitionStatus.PUBLISHED).stream()
				.filter(pack -> evaluate(pack) == Offerability.OFFERABLE).map(PackDefinition::getPackDefinitionId)
				.toList();
	}

	/** What a buyer may know about a pack on sale. No template ids and no stock. */
	public record Offer(UUID packId, UUID brandId, UUID collectionId, String name, long priceMinor, String currency,
			int cardCount, Instant saleEndsAt, List<OfferedSlot> slots) {
	}

	public record OfferedSlot(int cards, List<OfferedRarity> odds) {
	}

	/** Most likely first. */
	public record OfferedRarity(String rarity, int weightBp) {
	}

	/**
	 * The first `limit` packs that can be offered now, newest first.
	 *
	 * @param visibleSet whether the caller may show this set; asked first, so hidden packs take no place in the limit
	 */
	@Transactional(readOnly = true)
	public List<Offer> offers(int limit, Predicate<UUID> visibleSet) {
		return definitions.findByStatusOrderByCreatedAtDesc(PackDefinitionStatus.PUBLISHED).stream()
				.filter(pack -> visibleSet.test(pack.getCollectionId()))
				.flatMap(pack -> {
					Check check = check(pack);
					return check.offerability() == Offerability.OFFERABLE ? Stream.of(offer(pack, check.slots()))
							: Stream.empty();
				}).limit(limit).toList();
	}

	private Offer offer(PackDefinition pack, List<OfferSlot> offered) {
		Map<UUID, String> names = catalog.rarities(pack.getBrandId());
		return new Offer(pack.getPackDefinitionId(), pack.getBrandId(), pack.getCollectionId(), pack.getName(),
				pack.getPriceMinor(), pack.getCurrency(), pack.getCardCount(), pack.getSaleEndsAt(),
				offered.stream().map(slot -> new OfferedSlot(slot.itemCount(),
						slot.options().stream()
								.sorted(Comparator.comparingInt(OfferOption::weightBp).reversed())
								.map(o -> new OfferedRarity(names.get(o.rarityId()), o.weightBp())).toList()))
						.toList());
	}

	private Offerability evaluate(PackDefinition pack) {
		return check(pack).offerability();
	}

	private record Check(Offerability offerability, List<OfferSlot> slots, Map<UUID, List<UUID>> pools) {

		private Check(Offerability offerability) {
			this(offerability, List.of(), Map.of());
		}
	}

	private Check check(PackDefinition pack) {
		if (pack.getStatus() != PackDefinitionStatus.PUBLISHED) {
			return new Check(Offerability.NOT_PUBLISHED);
		}
		Instant now = Instant.now();
		if ((pack.getSaleStartsAt() != null && now.isBefore(pack.getSaleStartsAt()))
				|| (pack.getSaleEndsAt() != null && !now.isBefore(pack.getSaleEndsAt()))) {
			return new Check(Offerability.OUTSIDE_SALE_WINDOW);
		}
		if (!brandPolicy.isBrandActive(pack.getBrandId())) {
			return new Check(Offerability.BRAND_INACTIVE);
		}
		if (!catalog.isSetOnSale(pack.getBrandId(), pack.getCollectionId())) {
			return new Check(Offerability.TEMPLATE_UNAVAILABLE);
		}
		if (!catalog.isSetReleased(pack.getBrandId(), pack.getCollectionId())) {
			return new Check(Offerability.OUTSIDE_SALE_WINDOW);
		}
		List<OfferSlot> offered = offerSlots(pack);
		if (offered.isEmpty()) {
			return new Check(Offerability.SOLD_OUT);
		}
		List<PackTemplate> frozen = members.findByIdPackDefinitionId(pack.getPackDefinitionId());
		var ids = frozen.stream().map(PackTemplate::getTemplateId).toList();
		var published = catalog.stillPublished(pack.getBrandId(), ids);
		var inStock = catalog.withFreeSerial(published);
		Map<UUID, List<UUID>> pools = frozen.stream().filter(t -> inStock.contains(t.getTemplateId()))
				.collect(Collectors.groupingBy(PackTemplate::getRarityId,
						Collectors.mapping(PackTemplate::getTemplateId, Collectors.toList())));
		Map<UUID, Integer> demand = new HashMap<>();
		offered.forEach(slot -> slot.options()
				.forEach(option -> demand.merge(option.rarityId(), slot.itemCount(), Integer::sum)));
		boolean fillable = demand.entrySet().stream()
				.allMatch(e -> pools.getOrDefault(e.getKey(), List.of()).size() >= e.getValue());
		return fillable ? new Check(Offerability.OFFERABLE, offered, pools) : new Check(Offerability.SOLD_OUT);
	}

	private List<OfferSlot> offerSlots(PackDefinition pack) {
		List<PackSlot> packSlots = slots.findByPackDefinitionIdOrderBySlotOrder(pack.getPackDefinitionId());
		Map<UUID, List<PackSlotRarity>> options = odds
				.findByIdPackSlotIdIn(packSlots.stream().map(PackSlot::getPackSlotId).toList()).stream()
				.collect(Collectors.groupingBy(PackSlotRarity::getPackSlotId));
		return packSlots.stream()
				.map(slot -> new OfferSlot(slot.getPackSlotId(), slot.getItemCount(),
						options.getOrDefault(slot.getPackSlotId(), List.of()).stream()
								.map(o -> new OfferOption(o.getRarityId(), o.getWeightBp())).toList()))
				.toList();
	}
}
