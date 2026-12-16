package com.example.collectb.adc.service;

import java.time.Instant;
import java.util.UUID;

/** A sealed pack as its holder may see it: nothing about what is in it beyond the number of cards. */
public record SealedPackSummary(UUID packId, UUID packDefinitionId, UUID brandId, int cardCount, boolean openable,
		Instant acquiredAt, boolean transferConfirming) {
}
