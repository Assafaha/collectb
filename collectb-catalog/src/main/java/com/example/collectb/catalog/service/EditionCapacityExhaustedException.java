package com.example.collectb.catalog.service;

/** Every edition of the template has already been issued. */
public class EditionCapacityExhaustedException extends RuntimeException {

	public EditionCapacityExhaustedException(String message) {
		super(message);
	}
}
