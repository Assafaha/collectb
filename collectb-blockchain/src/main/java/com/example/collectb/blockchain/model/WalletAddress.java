package com.example.collectb.blockchain.model;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A public on-chain address (0x followed by 40 hex digits), stored lower case. It is public data and the only wallet
 * information the chain side ever needs: never a key, a seed or a provider reference.
 */
public record WalletAddress(String value) {

	private static final Pattern FORMAT = Pattern.compile("0x[0-9a-f]{40}");

	public WalletAddress {
		Objects.requireNonNull(value, "value");
		value = value.toLowerCase(Locale.ROOT);
		if (!FORMAT.matcher(value).matches()) {
			throw new IllegalArgumentException("not a wallet address");
		}
		if (value.equals("0x" + "0".repeat(40))) {
			throw new IllegalArgumentException("the zero address is not a wallet");
		}
	}
}
