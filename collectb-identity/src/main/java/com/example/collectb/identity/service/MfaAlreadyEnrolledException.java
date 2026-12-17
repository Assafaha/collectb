package com.example.collectb.identity.service;

/** The user already has an active authenticator; it must be disabled (with a step-up) before another is enrolled. */
public class MfaAlreadyEnrolledException extends RuntimeException {

	public MfaAlreadyEnrolledException() {
		super("An authenticator is already enrolled");
	}
}
