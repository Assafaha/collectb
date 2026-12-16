package com.example.collectb.purchase.web;

import java.time.Instant;
import java.util.UUID;

import com.example.collectb.commerce.model.OrderStatus;
import com.example.collectb.commerce.service.HoldOrder;

/** A buyer's own order. No contract terms, fee or contents; the pack id only once the pack is theirs. */
public record OrderResponse(UUID orderId, UUID packDefinitionId, String name, UUID brandId, long priceMinor,
		String currency, String status, Instant expiresAt, UUID packId) {

	static OrderResponse from(HoldOrder order, String name) {
		return new OrderResponse(order.orderId(), order.packDefinitionId(), name, order.brandId(), order.priceMinor(),
				order.currency(), order.status().name(), order.expiresAt(),
				order.status() == OrderStatus.FULFILLED ? order.packId() : null);
	}
}
