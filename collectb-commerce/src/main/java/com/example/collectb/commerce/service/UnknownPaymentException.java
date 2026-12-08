package com.example.collectb.commerce.service;

/** An event for no payment we know. Nothing is stored, so a redelivery can still succeed. */
public class UnknownPaymentException extends RuntimeException {

	public UnknownPaymentException(String message) {
		super(message);
	}
}
