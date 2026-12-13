package com.example.collectb.commerce.service;

/** The key was already used for a different pack. */
public class CheckoutIdempotencyConflictException extends RuntimeException {

	public CheckoutIdempotencyConflictException() {
		super("The idempotency key was already used for another pack");
	}
}
