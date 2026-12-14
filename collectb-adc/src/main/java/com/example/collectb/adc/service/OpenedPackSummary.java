package com.example.collectb.adc.service;

import java.time.Instant;
import java.util.UUID;

/** A pack the collector has opened, without its cards. */
public record OpenedPackSummary(UUID packId, UUID packDefinitionId, UUID brandId, int cardCount, Instant openedAt) {
}
