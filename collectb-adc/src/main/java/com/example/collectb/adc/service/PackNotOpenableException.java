package com.example.collectb.adc.service;

/** The pack is the collector's, but cannot be opened yet. */
public class PackNotOpenableException extends RuntimeException {

	public PackNotOpenableException() {
		super("This pack is still being confirmed. Try again later.");
	}

	public PackNotOpenableException(String message) {
		super(message);
	}
}
