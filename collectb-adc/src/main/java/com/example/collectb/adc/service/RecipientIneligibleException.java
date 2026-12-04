package com.example.collectb.adc.service;

import java.util.UUID;

/** The collector exists but may not receive an ADC right now; {@code reason} names the primary cause. */
public class RecipientIneligibleException extends RuntimeException {

	private final String reason;

	public RecipientIneligibleException(UUID collectorId, String reason) {
		super("Collector " + collectorId + " cannot receive an ADC: " + reason);
		this.reason = reason;
	}

	public String getReason() {
		return reason;
	}
}
