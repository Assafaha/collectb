package com.example.collectb.pack.service;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** What Catalog and the serial pool say about a pack's set and rarities, implemented in the Platform API. */
public interface PackCatalogPolicy {

	/** The brand's own published collection; another brand's is indistinguishable from a missing one. */
	boolean isSetOnSale(UUID brandId, UUID collectionId);

	/** As {@link #isSetOnSale}, and past its release date. */
	boolean isSetReleased(UUID brandId, UUID collectionId);

	/** The brand's rarity ids and names, lowest first. */
	Map<UUID, String> rarities(UUID brandId);

	/** The collection's published templates of each of these rarities; a rarity with none has no entry. */
	Map<UUID, List<UUID>> publishedPools(UUID collectionId, Set<UUID> rarityIds);

	/** Those of these templates that are the brand's and still published, with their collection. */
	Set<UUID> stillPublished(UUID brandId, Collection<UUID> templateIds);

	/** Those of these templates that have a serial free right now. */
	Set<UUID> withFreeSerial(Collection<UUID> templateIds);
}
