package com.example.collectb.vault;

import java.util.UUID;

/** Event {@code pack.transferred} v1: a sealed pack changed hands. Names no collector and no ADC (PK-04). */
public record PackTransferred(UUID packId, UUID transferId) {
}
