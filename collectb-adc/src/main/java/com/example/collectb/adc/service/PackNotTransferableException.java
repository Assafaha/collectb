package com.example.collectb.adc.service;

/** The pack is the collector's, but cannot be moved now. */
public class PackNotTransferableException extends RuntimeException {

	public PackNotTransferableException() {
		super("This pack cannot be transferred. Contact support.");
	}
}
