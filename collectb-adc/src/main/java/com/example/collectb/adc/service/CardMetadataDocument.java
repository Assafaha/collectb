package com.example.collectb.adc.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * The metadata file of one card (CAT-09): the ERC-721 shape (name, description, image, attributes) plus a
 * {@code collectb} block with the facts the issuance hash covers, so that anyone who is later shown the secret salt can
 * check the hash. The salt is never in the file, and neither is anything about the owner. Built as canonical JSON, so
 * the stored bytes are the bytes that are hashed.
 */
public final class CardMetadataDocument {

	/** Version of this layout; written into the file and stored with the card, so a later layout can coexist. */
	public static final int VERSION = 1;

	private CardMetadataDocument() {
	}

	public static byte[] build(CardTemplateFactsPort.Facts facts, UUID adcId, long serial) {
		Map<String, Object> document = new LinkedHashMap<>();
		document.put("name", facts.displayName() + " #" + serial);
		document.put("description", description(facts));
		if (facts.imageUri() != null && !facts.imageUri().isBlank()) {
			document.put("image", facts.imageUri());
		}
		List<Object> attributes = new ArrayList<>();
		if (facts.rarityName() != null && !facts.rarityName().isBlank()) {
			attributes.add(attribute(null, "Rarity", facts.rarityName()));
		}
		attributes.add(attribute("number", "Serial", serial));
		attributes.add(attribute("number", "Edition size", (long) facts.editionSize()));
		if (facts.collectionName() != null && !facts.collectionName().isBlank()) {
			attributes.add(attribute(null, "Collection", facts.collectionName()));
		}
		if (facts.traits() != null) {
			new TreeMap<>(facts.traits()).forEach((name, value) -> attributes.add(attribute(null, name, value)));
		}
		document.put("attributes", attributes);
		Map<String, Object> ours = new LinkedHashMap<>();
		ours.put("adcId", adcId.toString());
		ours.put("brandId", facts.brandId().toString());
		ours.put("hashVersion", 1);
		ours.put("serial", serial);
		ours.put("templateId", facts.templateId().toString());
		document.put("collectb", ours);
		return CanonicalJson.toBytes(document);
	}

	private static String description(CardTemplateFactsPort.Facts facts) {
		if (facts.collectionDescription() != null && !facts.collectionDescription().isBlank()) {
			return facts.collectionDescription().trim();
		}
		return facts.collectionName() == null || facts.collectionName().isBlank() ? facts.displayName()
				: facts.displayName() + " from " + facts.collectionName();
	}

	private static Map<String, Object> attribute(String displayType, String traitType, Object value) {
		Map<String, Object> attribute = new LinkedHashMap<>();
		if (displayType != null) {
			attribute.put("display_type", displayType);
		}
		attribute.put("trait_type", traitType);
		attribute.put("value", value);
		return attribute;
	}
}
