package com.example.collectb.adc.service;

import java.util.UUID;

/** A held or sealed pack failed its seal check (PK-23). The message names the pack and the reason, never contents. */
public class PackIntegrityException extends RuntimeException {

	public enum Reason {
		RECORD_MISSING,
		/**
		 * Usually a missing key, so the pack can be checked again once it is configured. A changed key id looks the same:
		 * alert, and do not retry without end.
		 */
		UNKNOWN_KEY, MALFORMED, MISMATCH
	}

	private final transient UUID packId;
	private final Reason reason;

	public PackIntegrityException(UUID packId, Reason reason) {
		super("Pack " + packId + " failed its integrity check: " + reason);
		this.packId = packId;
		this.reason = reason;
	}

	public UUID packId() {
		return packId;
	}

	public Reason reason() {
		return reason;
	}
}
