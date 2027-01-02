package com.example.collectb.adc.service;

/** The issuance, as it is now, does not allow this. The message is for the brand. */
public class IssuanceConflictException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public IssuanceConflictException(String message) {
		super(message);
	}
}
