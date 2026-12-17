package com.example.collectb.adc.service;

/** An operator action that the mint attempt, as it is now, does not allow. The message is for the operator. */
public class PackMintConflictException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public PackMintConflictException(String message) {
		super(message);
	}
}
