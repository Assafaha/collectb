package com.example.collectb.catalog.service;

import java.util.Map;
import java.util.UUID;

/**
 * What the metadata file of a card says about its template (CAT-09): a snapshot, not the JPA entity. {@code imageUri} is
 * the artwork's delivery address if it has one, otherwise null.
 */
public record TemplateCardFacts(UUID templateId, UUID brandId, String collectionName, String collectionDescription,
		String displayName, String rarityName, int editionSize, Map<String, String> traits, String imageUri) {
}
