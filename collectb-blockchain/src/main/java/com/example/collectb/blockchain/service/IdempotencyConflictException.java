package com.example.collectb.blockchain.service;

/** The idempotency key was used before with different content. Definitive: use the original content or a new key. */
public class IdempotencyConflictException extends BlockchainException {

	private static final long serialVersionUID = 1L;

	public IdempotencyConflictException(String message) {
		super(message);
	}
}
