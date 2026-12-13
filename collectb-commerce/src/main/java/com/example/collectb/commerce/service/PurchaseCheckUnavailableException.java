package com.example.collectb.commerce.service;

import java.util.UUID;

/** The checks cannot be run now, for example because a seal key is missing; try again later. */
public class PurchaseCheckUnavailableException extends RuntimeException {

	public PurchaseCheckUnavailableException(UUID orderId) {
		super("The purchase cannot be checked right now: " + orderId);
	}
}
