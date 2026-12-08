package com.example.collectb.commerce.service;

/**
 * The provider accepted a request. {@code clientSecret}, when a provider has one, is handed to the buyer's browser and
 * is never stored or logged.
 */
public record PaymentSubmission(String providerRef, String clientSecret) {

	@Override
	public String toString() {
		return "PaymentSubmission[providerRef=" + providerRef + "]";
	}
}
