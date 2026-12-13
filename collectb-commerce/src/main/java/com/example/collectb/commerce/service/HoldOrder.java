package com.example.collectb.commerce.service;

import java.time.Instant;
import java.util.UUID;

import com.example.collectb.commerce.entity.PurchaseOrder;
import com.example.collectb.commerce.model.OrderStatus;

/** An order as callers see it: never the contents of the pack. */
public record HoldOrder(UUID orderId, UUID buyerCollectorId, UUID packDefinitionId, UUID brandId, UUID packId,
		long priceMinor, String currency, UUID brandTermsId, Integer platformFeeBps, OrderStatus status,
		Instant expiresAt) {

	static HoldOrder of(PurchaseOrder order) {
		return new HoldOrder(order.getOrderId(), order.getBuyerCollectorId(), order.getPackDefinitionId(),
				order.getBrandId(), order.getPackId(), order.getPriceMinor(), order.getCurrency(),
				order.getBrandTermsId(), order.getPlatformFeeBps(), order.getStatus(), order.getExpiresAt());
	}
}
