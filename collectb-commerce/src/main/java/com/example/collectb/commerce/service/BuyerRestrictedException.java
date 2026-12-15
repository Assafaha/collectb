package com.example.collectb.commerce.service;

import java.util.UUID;

/** The collector may not buy because of their age or where they are (PK-63). */
public class BuyerRestrictedException extends BuyerNotEligibleException {

	public enum Reason {
		AGE_UNCONFIRMED, UNDERAGE, LOCATION_UNKNOWN, LOCATION_BLOCKED
	}

	private final Reason reason;

	public BuyerRestrictedException(UUID collectorId, Reason reason) {
		super(collectorId);
		this.reason = reason;
	}

	public Reason reason() {
		return reason;
	}
}
