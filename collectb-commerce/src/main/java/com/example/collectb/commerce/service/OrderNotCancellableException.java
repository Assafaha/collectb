package com.example.collectb.commerce.service;

import java.util.UUID;

/** Money may already be moving. */
public class OrderNotCancellableException extends RuntimeException {

	public OrderNotCancellableException(UUID orderId) {
		super("This order is being paid and cannot be cancelled: " + orderId);
	}
}
