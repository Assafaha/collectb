package com.example.collectb.catalog.service;

import java.util.Map;
import java.util.UUID;

/**
 * A published template in a released collection. {@code brandId} and {@code mediaAssetId} are for the composing layer;
 * the media asset id is not part of any public response.
 */
public record PublishedTemplate(UUID templateId, UUID collectionId, UUID brandId, String templateCode,
		String displayName, String rarity, int editionSize, Map<String, String> traits, UUID mediaAssetId,
		String mediaContentType) {
}
