package com.example.collectb.commerce.service;

import java.util.UUID;

/** The order ended or its hold ran out. */
public class OrderNotPayableException extends RuntimeException {

	public OrderNotPayableException(UUID orderId) {
		super("This order can no longer be paid: " + orderId);
	}
}
