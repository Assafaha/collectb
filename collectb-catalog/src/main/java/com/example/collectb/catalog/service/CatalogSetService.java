package com.example.collectb.catalog.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.catalog.model.CollectionStatus;
import com.example.collectb.catalog.model.TemplateStatus;
import com.example.collectb.catalog.repository.CollectibleTemplateRepository;
import com.example.collectb.catalog.repository.CollectionRepository;
import com.example.collectb.catalog.repository.RarityRepository;

/**
 * What a pack needs to know about a set and a brand's rarities (PK-25). Internal, with no authorization of its own: the
 * caller must have scoped the brand already.
 */
@Service
@Transactional(readOnly = true)
public class CatalogSetService {

	private final CollectionRepository collections;
	private final CollectibleTemplateRepository templates;
	private final RarityRepository rarities;

	public CatalogSetService(CollectionRepository collections, CollectibleTemplateRepository templates,
			RarityRepository rarities) {
		this.collections = collections;
		this.templates = templates;
		this.rarities = rarities;
	}

	/** False for another brand's collection, an unknown one and an unpublished one alike. */
	public boolean isPublishedCollection(UUID brandId, UUID collectionId) {
		return collections.findById(collectionId).filter(c -> c.getBrandId().equals(brandId)
				&& c.getReleaseStatus() == CollectionStatus.PUBLISHED).isPresent();
	}

	/** Published and past its release date: a set can be packed before then, but not sold. */
	public boolean isReleasedCollection(UUID brandId, UUID collectionId) {
		return collections.findById(collectionId).filter(c -> c.getBrandId().equals(brandId)
				&& c.getReleaseStatus() == CollectionStatus.PUBLISHED
				&& (c.getReleaseStartAt() == null || !c.getReleaseStartAt().isAfter(Instant.now()))).isPresent();
	}

	/** Id to name, lowest rarity first. */
	public Map<UUID, String> rarityNames(UUID brandId) {
		Map<UUID, String> names = new LinkedHashMap<>();
		rarities.findByBrandIdOrderBySortOrder(brandId).forEach(r -> names.put(r.getRarityId(), r.getName()));
		return names;
	}

	/** The collection's published templates of these rarities; a rarity with none has no entry. */
	public Map<UUID, List<UUID>> publishedTemplatesByRarity(UUID collectionId, Collection<UUID> rarityIds) {
		Map<UUID, List<UUID>> pools = new LinkedHashMap<>();
		if (rarityIds.isEmpty()) {
			return pools;
		}
		for (Object[] row : templates.findIdsByRarity(collectionId, TemplateStatus.PUBLISHED, rarityIds)) {
			pools.computeIfAbsent((UUID) row[0], id -> new ArrayList<>()).add((UUID) row[1]);
		}
		return pools;
	}
}
