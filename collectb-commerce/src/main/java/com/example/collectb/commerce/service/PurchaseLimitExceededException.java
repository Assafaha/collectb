package com.example.collectb.commerce.service;

/** The collector has bought as many of this pack as one may. */
public class PurchaseLimitExceededException extends RuntimeException {

	public PurchaseLimitExceededException(int limit) {
		super("The limit of " + limit + " of this pack per collector is reached");
	}
}
