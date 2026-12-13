package com.example.collectb.commerce.service;

/** The buyer already holds as many packs as allowed. */
public class HoldLimitExceededException extends RuntimeException {

	public HoldLimitExceededException(int limit) {
		super("At most " + limit + " packs can be held at once");
	}
}
