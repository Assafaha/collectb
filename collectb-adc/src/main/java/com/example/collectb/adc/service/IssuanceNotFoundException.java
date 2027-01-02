package com.example.collectb.adc.service;

/**
 * No card with this id was issued directly to a collector. Also said of a card from a pack, so nobody learns that a sealed
 * pack holds it.
 */
public class IssuanceNotFoundException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public IssuanceNotFoundException() {
		super("There is no such issuance");
	}
}
