package com.example.collectb.adc.service;

import java.util.Map;
import java.util.UUID;

/**
 * What the card metadata file needs to know about a card's template (CAT-09). Implemented in platform-api over the
 * Catalog, so this module never depends on Catalog. Works for a published or a retired template, because a card bought
 * before a retirement still needs its file.
 */
public interface CardTemplateFactsPort {

	/** @throws CardFactsUnavailableException if the template is not there or was never published */
	Facts facts(UUID templateId);

	/**
	 * Copied out of the Catalog. {@code imageUri} is a stable https address of the artwork, or null if there is none.
	 */
	record Facts(UUID templateId, UUID brandId, String collectionName, String collectionDescription,
			String displayName, String rarityName, int editionSize, Map<String, String> traits, String imageUri) {
	}

	class CardFactsUnavailableException extends RuntimeException {

		public CardFactsUnavailableException(UUID templateId) {
			super("No published template " + templateId);
		}
	}
}
