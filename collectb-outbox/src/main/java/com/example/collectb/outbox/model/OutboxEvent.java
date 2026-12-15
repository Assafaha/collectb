package com.example.collectb.outbox.model;

import java.time.Instant;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/** An event as a consumer receives it. {@code attempts} counts earlier failed deliveries. */
public record OutboxEvent(UUID eventId, EventType type, UUID aggregateId, UUID correlationId, JsonNode payload,
		Instant createdAt, int attempts) {
}
