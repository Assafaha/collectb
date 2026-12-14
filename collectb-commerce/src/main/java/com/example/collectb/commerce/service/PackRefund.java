package com.example.collectb.commerce.service;

import java.time.Instant;
import java.util.UUID;

import com.example.collectb.commerce.model.OrderStatus;

/** A requested refund. {@code orderStatus} is REFUND_PENDING until the provider reports the money returned. */
public record PackRefund(UUID refundId, UUID packId, UUID orderId, OrderStatus orderStatus, Instant requestedAt) {
}
