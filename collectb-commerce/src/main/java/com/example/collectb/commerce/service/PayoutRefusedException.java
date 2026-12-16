package com.example.collectb.commerce.service;

/** No payout was made; {@link #reason} says why. */
public class PayoutRefusedException extends RuntimeException {

	public enum Reason {
		NO_TERMS, NO_PAYOUT_PROVIDER, NOTHING_AVAILABLE, BELOW_MINIMUM
	}

	private final Reason reason;

	public PayoutRefusedException(Reason reason) {
		super(reason.name());
		this.reason = reason;
	}

	public Reason reason() {
		return reason;
	}
}
