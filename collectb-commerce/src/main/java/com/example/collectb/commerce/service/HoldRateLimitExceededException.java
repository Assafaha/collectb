package com.example.collectb.commerce.service;

/** The buyer has started too many holds lately without paying. */
public class HoldRateLimitExceededException extends RuntimeException {

	public HoldRateLimitExceededException(int limit) {
		super("At most " + limit + " unpaid holds can be started in 24 hours");
	}
}
