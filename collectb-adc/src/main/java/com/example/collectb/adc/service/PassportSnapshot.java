package com.example.collectb.adc.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import com.example.collectb.adc.model.PassportAuthenticity;
import com.example.collectb.adc.model.PassportChangeReason;
import com.example.collectb.adc.model.PassportStatus;

/**
 * The text of one passport version (A-10): canonical JSON, and the SHA-256 of exactly these characters. It says which
 * card it is only through the salted issuance hash. The template, serial, salt, metadata file, pack, wallet and owner
 * must stay out: the snapshot also exists while the card's pack is sealed, and the hash of version 1 is public.
 */
record PassportSnapshot(String text, String hash) {

	static final int SCHEMA_VERSION = 1;

	static PassportSnapshot of(UUID passportId, UUID adcId, int version, String issuanceHash, String previousHash,
			PassportAuthenticity authenticity, PassportStatus status, PassportChangeReason reason, Instant createdAt) {
		Map<String, Object> fields = new HashMap<>();
		fields.put("schemaVersion", SCHEMA_VERSION);
		fields.put("canonicalization", "RFC8785");
		fields.put("hashAlgorithm", "SHA-256");
		fields.put("passportId", passportId.toString());
		fields.put("adcId", adcId.toString());
		fields.put("versionNumber", version);
		fields.put("issuanceHash", issuanceHash);
		fields.put("previousVersionHash", previousHash);
		fields.put("authenticityStatus", authenticity.name());
		fields.put("status", status.name());
		fields.put("changeReason", reason.name());
		fields.put("createdAt", createdAt.toString());
		byte[] canonical = CanonicalJson.toBytes(fields);
		try {
			return new PassportSnapshot(new String(canonical, StandardCharsets.UTF_8),
					HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical)));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
