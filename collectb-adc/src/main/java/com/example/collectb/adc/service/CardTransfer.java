package com.example.collectb.adc.service;

import java.time.Instant;
import java.util.UUID;

/** One card that changed hands in the ledger; the chain follows. */
public record CardTransfer(UUID transferId, UUID adcId, UUID fromCollectorId, UUID toCollectorId, Instant createdAt) {
}
