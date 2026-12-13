package com.example.collectb.commerce.service;

import java.util.UUID;

/** No such order for this buyer: another buyer's order looks the same. */
public class OrderNotFoundException extends RuntimeException {

	public OrderNotFoundException(UUID orderId) {
		super("No order " + orderId);
	}
}
