package com.example.collectb.commerce.model;

import java.util.UUID;

/** Event {@code pack.mint-requested} v1: mint the ADCs of this pack as one batch. Names no ADC (PK-04). */
public record PackMintRequested(UUID orderId, UUID packId) {
}
