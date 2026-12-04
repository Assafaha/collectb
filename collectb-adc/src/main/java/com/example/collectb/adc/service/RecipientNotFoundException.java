package com.example.collectb.adc.service;

import java.util.UUID;

/** No collector exists for the id: a client error (unknown recipient), distinct from an ineligible one. */
public class RecipientNotFoundException extends RuntimeException {

	public RecipientNotFoundException(UUID collectorId) {
		super("Collector " + collectorId + " does not exist");
	}
}
