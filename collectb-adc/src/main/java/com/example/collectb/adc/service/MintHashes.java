package com.example.collectb.adc.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/**
 * The two proofs of a mint (decision D-04): SHA-256 over a canonical JSON with sorted keys and no spaces (the subset of
 * JCS these values need). The issuance hash covers the ADC's identity and a private salt, so it proves nothing about the
 * card to anyone without the salt and reveals no template while a pack is sealed. The passport hash is a stand-in for the
 * hash of the initial passport version (A-10 is not built): it covers the ADC and its issuance hash only.
 */
final class MintHashes {

	private MintHashes() {
	}

	static String issuance(UUID adcId, UUID brandId, UUID templateId, long serial, byte[] salt) {
		return sha256("{\"adcId\":\"" + adcId + "\",\"brandId\":\"" + brandId + "\",\"salt\":\""
				+ HexFormat.of().formatHex(salt) + "\",\"serial\":" + serial + ",\"templateId\":\"" + templateId
				+ "\",\"v\":1}");
	}

	static String passport(UUID adcId, String issuanceHash) {
		return sha256("{\"adcId\":\"" + adcId + "\",\"issuanceHash\":\"" + issuanceHash
				+ "\",\"kind\":\"initial\",\"v\":1}");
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
