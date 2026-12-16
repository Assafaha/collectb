package com.example.collectb.adc.service;

/** The sender already used this idempotency key for a different transfer. */
public class PackTransferConflictException extends RuntimeException {

	public PackTransferConflictException() {
		super("This idempotency key was already used for another transfer");
	}
}
