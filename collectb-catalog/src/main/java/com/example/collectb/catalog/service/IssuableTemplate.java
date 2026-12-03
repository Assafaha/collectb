package com.example.collectb.catalog.service;

import java.util.UUID;

/** The published template facts an issuance needs; a snapshot, not the JPA entity, so callers never touch Catalog tables. */
public record IssuableTemplate(
		UUID templateId,
		UUID collectionId,
		UUID brandId,
		String templateCode,
		String displayName,
		int editionSize,
		long remainingEditions,
		String metadataSchemaVersion,
		String metadataUri,
		String metadataHash) {
}
