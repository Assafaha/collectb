package com.example.collectb.pack.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.pack.entity.PackDefinition;
import com.example.collectb.pack.entity.PackSlot;
import com.example.collectb.pack.entity.PackSlotTemplate;
import com.example.collectb.pack.model.PackDefinitionStatus;
import com.example.collectb.pack.repository.PackDefinitionRepository;
import com.example.collectb.pack.repository.PackSlotRepository;
import com.example.collectb.pack.repository.PackSlotTemplateRepository;

/**
 * Whether a pack can be offered to collectors now: published, inside its sale window, its brand licensed, every pool
 * template still published, and every slot fillable from templates that have a free serial (held serials are not
 * free). There is no fallback rule.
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
		/** A pool template was retired or unpublished, or its collection was. */
		TEMPLATE_UNAVAILABLE,
		/** A slot has fewer templates with stock than it has cards. */
		SOLD_OUT
	}

	private final PackDefinitionRepository definitions;
	private final PackSlotRepository slots;
	private final PackSlotTemplateRepository members;
	private final PackSlotTemplatePolicy templatePolicy;
	private final PackBrandPolicy brandPolicy;

	public PackOfferabilityService(PackDefinitionRepository definitions, PackSlotRepository slots,
			PackSlotTemplateRepository members, PackSlotTemplatePolicy templatePolicy, PackBrandPolicy brandPolicy) {
		this.definitions = definitions;
		this.slots = slots;
		this.members = members;
		this.templatePolicy = templatePolicy;
		this.brandPolicy = brandPolicy;
	}

	@Transactional(readOnly = true)
	public Offerability evaluate(UUID packDefinitionId) {
		return definitions.findById(packDefinitionId).map(this::evaluate).orElse(Offerability.NOT_PUBLISHED);
	}

	/** Ids of the published packs that can be offered now, newest first; no entity leaves the module. */
	@Transactional(readOnly = true)
	public List<UUID> listOfferable() {
		return definitions.findByStatusOrderByCreatedAtDesc(PackDefinitionStatus.PUBLISHED).stream()
				.filter(pack -> evaluate(pack) == Offerability.OFFERABLE).map(PackDefinition::getPackDefinitionId)
				.toList();
	}

	private Offerability evaluate(PackDefinition pack) {
		if (pack.getStatus() != PackDefinitionStatus.PUBLISHED) {
			return Offerability.NOT_PUBLISHED;
		}
		Instant now = Instant.now();
		if ((pack.getSaleStartsAt() != null && now.isBefore(pack.getSaleStartsAt()))
				|| (pack.getSaleEndsAt() != null && !now.isBefore(pack.getSaleEndsAt()))) {
			return Offerability.OUTSIDE_SALE_WINDOW;
		}
		if (!brandPolicy.isBrandActive(pack.getBrandId())) {
			return Offerability.BRAND_INACTIVE;
		}
		var pools = members.findByPackDefinitionId(pack.getPackDefinitionId()).stream()
				.collect(Collectors.groupingBy(PackSlotTemplate::getPackSlotId,
						Collectors.mapping(PackSlotTemplate::getTemplateId, Collectors.toList())));
		List<PackSlot> packSlots = slots.findByPackDefinitionIdOrderBySlotOrder(pack.getPackDefinitionId());
		if (packSlots.isEmpty()) {
			return Offerability.SOLD_OUT;
		}
		var eligibility = templatePolicy.evaluate(pack.getBrandId(),
				pools.values().stream().flatMap(List::stream).collect(Collectors.toSet()));
		if (eligibility.values().stream().anyMatch(result -> result == PackSlotTemplatePolicy.TemplateEligibility.NOT_PUBLISHED
				|| result == PackSlotTemplatePolicy.TemplateEligibility.NOT_AVAILABLE)) {
			return Offerability.TEMPLATE_UNAVAILABLE;
		}
		// a template appears once per pack, so slots never compete for the same one
		boolean fillable = packSlots.stream().allMatch(slot -> pools.getOrDefault(slot.getPackSlotId(), List.of())
				.stream().filter(id -> eligibility.get(id) == PackSlotTemplatePolicy.TemplateEligibility.ELIGIBLE)
				.count() >= slot.getItemCount());
		return fillable ? Offerability.OFFERABLE : Offerability.SOLD_OUT;
	}
}
