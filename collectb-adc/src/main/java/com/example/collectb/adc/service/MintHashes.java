package com.example.collectb.adc.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/**
 * The issuance hash of a mint (decision D-04): SHA-256 over a canonical JSON with sorted keys and no spaces (the subset of
 * JCS these values need). It covers the ADC's identity and a private salt, so it proves nothing about the
 * card to anyone without the salt and reveals no template while a pack is sealed. The other hash of a mint is that of the
 * first passport version ({@link DigitalPassportService}).
 */
final class MintHashes {

	private MintHashes() {
	}

	static String issuance(UUID adcId, UUID brandId, UUID templateId, long serial, byte[] salt) {
		return sha256("{\"adcId\":\"" + adcId + "\",\"brandId\":\"" + brandId + "\",\"salt\":\""
				+ HexFormat.of().formatHex(salt) + "\",\"serial\":" + serial + ",\"templateId\":\"" + templateId
				+ "\",\"v\":1}");
	}

	private static String sha256(String canonical) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
					.digest(canonical.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
