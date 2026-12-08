package com.example.collectb.commerce.mock;

/** How the mock provider reports on a payment. */
public enum MockScenario {
	/** Every request is confirmed. */
	SUCCESS,
	/** The authorization is refused. */
	FAILURE,
	/** Confirmations are held until {@link MockPaymentProvider#release()}. */
	DELAYED,
	/** Every event is delivered twice with the same event id. */
	DUPLICATE,
	/** The authorization confirmation arrives after the capture confirmation. */
	OUT_OF_ORDER
}
