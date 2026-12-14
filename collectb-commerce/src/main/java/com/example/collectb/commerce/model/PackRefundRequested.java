package com.example.collectb.commerce.model;

import java.util.UUID;

/** Event {@code pack.refund-requested} v1: the pack was voided and its money is to go back. */
public record PackRefundRequested(UUID orderId, UUID packId, UUID refundId) {
}
