package com.example.collectb.catalog.service;

import java.time.Instant;
import java.util.UUID;

public record PublishedCollection(UUID collectionId, UUID brandId, String collectionCode, String name,
		String description, Instant releaseStartAt, Instant releaseEndAt) {
}
