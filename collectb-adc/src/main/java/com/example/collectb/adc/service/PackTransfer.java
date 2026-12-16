package com.example.collectb.adc.service;

import java.time.Instant;
import java.util.UUID;

/** A sealed pack's move to another collector (PK-33). Names no ADC: the pack is still sealed. */
public record PackTransfer(UUID transferId, UUID packId, UUID fromCollectorId, UUID toCollectorId, Instant at) {
}
