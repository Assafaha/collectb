package com.example.collectb.publiccatalog.web;

import java.time.Instant;
import java.util.UUID;

import com.example.collectb.catalog.service.PublishedCollection;

public record PublicCollectionResponse(UUID collectionId, UUID brandId, String collectionCode, String name,
		String description, Instant releaseStartAt, Instant releaseEndAt) {

	static PublicCollectionResponse from(PublishedCollection collection) {
		return new PublicCollectionResponse(collection.collectionId(), collection.brandId(),
				collection.collectionCode(), collection.name(), collection.description(), collection.releaseStartAt(),
				collection.releaseEndAt());
	}
}
