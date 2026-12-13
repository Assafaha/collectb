package com.example.collectb.commerce.service;

/** The pack is not on sale; the reason is for the caller to translate. */
public class PackNotOfferableException extends RuntimeException {

	public PackNotOfferableException(String reason) {
		super("The pack is not on sale: " + reason);
	}
}
