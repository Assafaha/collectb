package com.example.collectb.adc.service;

/** The idempotency key was already used for a different issuance request (template or collector differs). */
public class IdempotencyKeyConflictException extends RuntimeException {

	public IdempotencyKeyConflictException(String idempotencyKey) {
		super("Idempotency key '" + idempotencyKey + "' was already used for a different issuance request");
	}
}
