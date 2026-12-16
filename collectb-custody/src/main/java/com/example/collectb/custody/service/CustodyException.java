package com.example.collectb.custody.service;

/**
 * A custody operation failed. The message never carries a provider response, address or key material. Callers treat
 * the plain type as a definitive refusal and {@link CustodyUnavailableException} as worth retrying.
 */
public class CustodyException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public CustodyException(String message) {
		super(message);
	}
}
