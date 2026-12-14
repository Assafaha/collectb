package com.example.collectb.commerce.service;

/** The sale cannot be refunded. The message says why, for the operator. */
public class PackNotRefundableException extends RuntimeException {

	public PackNotRefundableException(String message) {
		super(message);
	}
}
