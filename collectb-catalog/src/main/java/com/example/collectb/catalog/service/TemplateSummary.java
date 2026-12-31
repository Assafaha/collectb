package com.example.collectb.catalog.service;

import java.util.UUID;

/**
 * The display facts about a template that other contexts may show next to something issued from it. {@code rarityLevel}
 * is the rarity's place in its brand's list, higher being rarer, or {@code null} without a rarity.
 */
public record TemplateSummary(UUID templateId, String displayName, String rarity, Integer rarityLevel, int editionSize,
		UUID collectionId, String collectionName) {
}
