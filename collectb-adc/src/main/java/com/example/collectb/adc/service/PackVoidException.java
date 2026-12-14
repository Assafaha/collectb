package com.example.collectb.adc.service;

/** The pack cannot be voided. The message says why, for the operator, and names nothing inside it. */
public class PackVoidException extends RuntimeException {

	public PackVoidException(String message) {
		super(message);
	}
}
