package com.example.collectb.identity.service;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.OptionalLong;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Time-based one-time passwords as in RFC 6238 (HMAC-SHA1, 30-second steps, 6 digits), which is what authenticator apps
 * implement. No state and no logging: callers decide what a step may be used for.
 */
public final class TotpGenerator {

	public static final int PERIOD_SECONDS = 30;
	public static final int DIGITS = 6;
	private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
	private static final SecureRandom RANDOM = new SecureRandom();

	private TotpGenerator() {
	}

	/** A new 160-bit secret, the size RFC 4226 recommends. */
	public static byte[] newSecret() {
		byte[] secret = new byte[20];
		RANDOM.nextBytes(secret);
		return secret;
	}

	public static long stepAt(Instant time) {
		return Math.floorDiv(time.getEpochSecond(), PERIOD_SECONDS);
	}

	public static String code(byte[] secret, long step) {
		return code(secret, step, DIGITS);
	}

	public static String code(byte[] secret, long step, int digits) {
		try {
			Mac mac = Mac.getInstance("HmacSHA1");
			mac.init(new SecretKeySpec(secret, "HmacSHA1"));
			byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
			int offset = hash[hash.length - 1] & 0x0f;
			int binary = (hash[offset] & 0x7f) << 24 | (hash[offset + 1] & 0xff) << 16 | (hash[offset + 2] & 0xff) << 8
					| (hash[offset + 3] & 0xff);
			int modulus = 1;
			for (int i = 0; i < digits; i++) {
				modulus *= 10;
			}
			return String.format("%0" + digits + "d", binary % modulus);
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException("HMAC-SHA1 is not available", e);
		}
	}

	/**
	 * The step whose code equals {@code submitted}, one step either side of {@code nowStep} allowed for clock drift,
	 * and only a step after {@code afterStep}: a code that was accepted once is never accepted again.
	 */
	public static OptionalLong matchingStep(byte[] secret, String submitted, long nowStep, Long afterStep) {
		if (submitted == null || !submitted.matches("[0-9]{" + DIGITS + "}")) {
			return OptionalLong.empty();
		}
		byte[] given = submitted.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
		OptionalLong found = OptionalLong.empty();
		for (long step = nowStep - 1; step <= nowStep + 1; step++) { // all three are always computed and compared
			boolean same = MessageDigest.isEqual(given, code(secret, step).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
			if (same && (afterStep == null || step > afterStep) && found.isEmpty()) {
				found = OptionalLong.of(step);
			}
		}
		return found;
	}

	public static String base32(byte[] bytes) {
		StringBuilder out = new StringBuilder();
		int buffer = 0;
		int bits = 0;
		for (byte b : bytes) {
			buffer = buffer << 8 | (b & 0xff);
			bits += 8;
			while (bits >= 5) {
				out.append(BASE32.charAt(buffer >> (bits - 5) & 31));
				bits -= 5;
			}
		}
		if (bits > 0) {
			out.append(BASE32.charAt(buffer << (5 - bits) & 31));
		}
		return out.toString();
	}
}
