package com.example.collectb.outbox.model;

import java.util.regex.Pattern;

/**
 * The versioned name of an event, such as {@code pack.purchase-confirmed} version 1. A field that is removed, renamed or
 * given another meaning needs a new version; consumers keep handling the old one while unpublished rows exist.
 */
public record EventType(String name, int version) {

	private static final int MAX_NAME_LENGTH = 100;
	// keep in step with ck_outbox_event_type
	private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+");

	public EventType {
		if (name == null || name.length() > MAX_NAME_LENGTH || !NAME.matcher(name).matches()) {
			throw new IllegalArgumentException("Event type names are dot-separated lower case words, at most "
					+ MAX_NAME_LENGTH + " characters");
		}
		if (version < 1) {
			throw new IllegalArgumentException("Event versions start at 1");
		}
	}
}
