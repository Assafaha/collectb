package com.example.collectb.commerce.model;

import java.util.UUID;

/** Event {@code pack.purchase-confirmed} v1: a pack was paid for and filled. Says nothing about what is in it. */
public record PurchaseConfirmed(UUID orderId, UUID packId, UUID brandId, UUID packDefinitionId) {
}
