package com.example.collectb.adc.service;

/** No such pack for this collector. It does not say whether the pack exists. */
public class PackNotFoundException extends RuntimeException {

	public PackNotFoundException() {
		super("Pack not found");
	}
}
