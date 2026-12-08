package com.example.collectb.commerce.service;

/** A provider notification as received. Neither part is logged or stored. */
public record RawProviderEvent(String body, String signature) {

	@Override
	public String toString() {
		return "RawProviderEvent[redacted]";
	}
}
