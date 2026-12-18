package com.example.collectb.identity.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Seals factor secrets at rest with AES-256-GCM (D-09). The credential and user ids are authenticated with the
 * ciphertext, so a sealed secret copied to another row does not open. The key comes from configuration; the key that
 * development uses is public, and startup fails under {@code prod}/{@code production} if it is used or no key is set.
 * Production target: a key wrapped by a KMS (not built).
 */
@Component
public class MfaSecretCipher {

	/** The development key, in application-development.properties. Never a real key. */
	static final String DEVELOPMENT_KEY = "ZGV2LW9ubHktbWZhLWtleS0zMi1ieXRlcy1sb25nISE=";
	static final String KEY_ID = "k1";

	private final SecretKeySpec key;
	private final SecureRandom random = new SecureRandom();

	public MfaSecretCipher(Environment environment, @Value("${collectb.identity.mfa.encryption-key:}") String encodedKey) {
		if (encodedKey == null || encodedKey.isBlank()) {
			throw new IllegalStateException("collectb.identity.mfa.encryption-key is not set");
		}
		byte[] bytes;
		try {
			bytes = Base64.getDecoder().decode(encodedKey.trim());
		}
		catch (IllegalArgumentException e) {
			throw new IllegalStateException("collectb.identity.mfa.encryption-key is not base64");
		}
		if (bytes.length != 32) {
			throw new IllegalStateException("collectb.identity.mfa.encryption-key must be 32 bytes");
		}
		if (DEVELOPMENT_KEY.equals(encodedKey.trim()) && environment.acceptsProfiles(Profiles.of("prod", "production"))) {
			throw new IllegalStateException("The development MFA encryption key must not be used in production");
		}
		this.key = new SecretKeySpec(bytes, "AES");
	}

	public String keyId() {
		return KEY_ID;
	}

	/** {@code base64(iv):base64(ciphertext)} */
	public String seal(UUID credentialId, UUID userId, byte[] secret) {
		try {
			byte[] iv = new byte[12];
			random.nextBytes(iv);
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
			cipher.updateAAD(aad(credentialId, userId));
			return Base64.getEncoder().encodeToString(iv) + ":" + Base64.getEncoder().encodeToString(cipher.doFinal(secret));
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException("The factor secret could not be sealed");
		}
	}

	public byte[] open(UUID credentialId, UUID userId, String sealed) {
		try {
			String[] parts = sealed.split(":", 2);
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, Base64.getDecoder().decode(parts[0])));
			cipher.updateAAD(aad(credentialId, userId));
			return cipher.doFinal(Base64.getDecoder().decode(parts[1]));
		}
		catch (GeneralSecurityException | RuntimeException e) {
			throw new IllegalStateException("The factor secret could not be opened");
		}
	}

	private static byte[] aad(UUID credentialId, UUID userId) {
		return (credentialId + "|" + userId).getBytes(StandardCharsets.UTF_8);
	}
}
