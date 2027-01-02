package com.example.collectb.audit.model;

import java.util.regex.Pattern;

/**
 * What a stored value may look like: an id, a state or a permission. The shape keeps out e-mail addresses, free text and
 * long tokens. It cannot recognise a short code or a password, so callers still never pass one.
 */
final class AuditValues {

	private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}");

	private AuditValues() {
	}

	static void requireSafe(String value, String what) {
		if (value == null || !SAFE.matcher(value).matches()) {
			// the value itself stays out of the message: it could be what must not be stored or logged
			throw new IllegalArgumentException("The " + what + " is not an id or a state");
		}
	}
}
