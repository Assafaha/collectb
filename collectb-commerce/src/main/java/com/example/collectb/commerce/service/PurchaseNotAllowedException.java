package com.example.collectb.commerce.service;

import java.util.UUID;

/** The buyer, brand or contents no longer allow the sale. The message names none of them. */
public class PurchaseNotAllowedException extends RuntimeException {

	public PurchaseNotAllowedException(UUID orderId) {
		super("This purchase cannot be completed: " + orderId);
	}
}
