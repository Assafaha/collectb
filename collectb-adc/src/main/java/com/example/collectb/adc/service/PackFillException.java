package com.example.collectb.adc.service;

import java.util.UUID;

/**
 * A paid pack cannot be filled as it is: something in the database disagrees with what was held. Needs a person; the
 * message never names a template or serial.
 */
public class PackFillException extends RuntimeException {

	public enum Reason {
		PACK_NOT_HELD, SERIAL_NOT_RESERVED
	}

	private final Reason reason;

	public PackFillException(UUID packId, Reason reason) {
		super("Pack " + packId + " cannot be filled: " + reason);
		this.reason = reason;
	}

	public Reason reason() {
		return reason;
	}
}
