package com.example.collectb.catalog.service;

import java.util.Locale;

/** Digest algorithms accepted for media checksums. The algorithm is derived from the hex digest length. */
public enum MediaChecksumAlgorithm {

	SHA_256("SHA-256", 64),
	SHA_512("SHA-512", 128);

	private final String jcaName;
	private final int hexLength;

	MediaChecksumAlgorithm(String jcaName, int hexLength) {
		this.jcaName = jcaName;
		this.hexLength = hexLength;
	}

	/** Name understood by {@link java.security.MessageDigest#getInstance(String)}. */
	public String jcaName() {
		return jcaName;
	}

	/** Algorithm for a SHA-256 (64) or SHA-512 (128) lowercase or uppercase hex digest. */
	public static MediaChecksumAlgorithm fromHexDigest(String hexDigest) {
		if (hexDigest != null) {
			String normalized = hexDigest.toLowerCase(Locale.ROOT);
			for (MediaChecksumAlgorithm algorithm : values()) {
				if (normalized.length() == algorithm.hexLength && normalized.matches("[0-9a-f]+")) {
					return algorithm;
				}
			}
		}
		throw new IllegalArgumentException("checksum must be a SHA-256 or SHA-512 hex digest");
	}
}
