package com.example.collectb.blockchain.model;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A 32-byte hash as 64 lower-case hex digits: the issuance hash or the initial passport version hash (D-04: SHA-256
 * over RFC 8785 canonical JSON). The only thing the platform puts on-chain about an ADC; never personal data.
 */
public record ProofHash(String hex) {

	private static final Pattern FORMAT = Pattern.compile("[0-9a-f]{64}");

	public ProofHash {
		Objects.requireNonNull(hex, "hex");
		hex = hex.toLowerCase(Locale.ROOT);
		if (!FORMAT.matcher(hex).matches()) {
			throw new IllegalArgumentException("not a 32-byte hex hash");
		}
	}
}
