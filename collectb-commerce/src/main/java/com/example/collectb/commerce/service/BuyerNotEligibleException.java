package com.example.collectb.commerce.service;

import java.util.UUID;

/** The collector may not buy. */
public class BuyerNotEligibleException extends RuntimeException {

	public BuyerNotEligibleException(UUID collectorId) {
		super("Collector " + collectorId + " may not buy");
	}
}
