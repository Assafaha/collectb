package com.example.collectb.blockchain.model;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/** A public transaction hash (0x followed by 64 hex digits), stored lower case. */
public record TransactionHash(String value) {

	private static final Pattern FORMAT = Pattern.compile("0x[0-9a-f]{64}");

	public TransactionHash {
		Objects.requireNonNull(value, "value");
		value = value.toLowerCase(Locale.ROOT);
		if (!FORMAT.matcher(value).matches()) {
			throw new IllegalArgumentException("not a transaction hash");
		}
	}
}
