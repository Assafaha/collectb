package com.example.collectb.identity.service;

/** The user has no active authenticator. */
public class MfaNotEnrolledException extends RuntimeException {

	public MfaNotEnrolledException() {
		super("No authenticator is enrolled");
	}
}
