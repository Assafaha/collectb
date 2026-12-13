package com.example.collectb.adc.service;

/** A slot could not be given enough serials. The message names no template: pack contents are hidden. */
public class PackSlotUnfillableException extends RuntimeException {

	public PackSlotUnfillableException() {
		super("A pack slot can no longer be filled");
	}
}
