package com.example.collectb.commerce.service;

/** The sale cannot go on. {@code reason} is a short code for records and logs, never for the collector. */
public class TradeNotAllowedException extends RuntimeException {

	private final String reason;

	public TradeNotAllowedException(String reason) {
		super(reason);
		this.reason = reason;
	}

	public String reason() {
		return reason;
	}
}
