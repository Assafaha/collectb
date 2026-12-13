package com.example.collectb.pack;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.catalog.service.CatalogSetService;
import com.example.collectb.catalog.service.TemplateAvailabilityService;
import com.example.collectb.pack.service.PackCatalogPolicy;

/** Combines what Catalog says about a set and its templates with what the serial pool says about stock. */
@Component
public class PackCatalogPolicyAdapter implements PackCatalogPolicy {

	private final CatalogSetService sets;
	private final TemplateAvailabilityService templates;
	private final EditionAllocationService editions;

	public PackCatalogPolicyAdapter(CatalogSetService sets, TemplateAvailabilityService templates,
			EditionAllocationService editions) {
		this.sets = sets;
		this.templates = templates;
		this.editions = editions;
	}

	@Override
	public boolean isSetOnSale(UUID brandId, UUID collectionId) {
		return sets.isPublishedCollection(brandId, collectionId);
	}

	@Override
	public boolean isSetReleased(UUID brandId, UUID collectionId) {
		return sets.isReleasedCollection(brandId, collectionId);
	}

	@Override
	public Map<UUID, String> rarities(UUID brandId) {
		return sets.rarityNames(brandId);
	}

	@Override
	public Map<UUID, List<UUID>> publishedPools(UUID collectionId, Set<UUID> rarityIds) {
		return sets.publishedTemplatesByRarity(collectionId, rarityIds);
	}

	@Override
	public Set<UUID> stillPublished(UUID brandId, Collection<UUID> templateIds) {
		return templates.findByIds(templateIds).values().stream()
				.filter(t -> t.brandId().equals(brandId) && t.issuable())
				.map(TemplateAvailabilityService.TemplateAvailability::templateId).collect(Collectors.toSet());
	}

	@Override
	public Set<UUID> withFreeSerial(Collection<UUID> templateIds) {
		return editions.templatesWithFreeSerial(templateIds);
	}
}
