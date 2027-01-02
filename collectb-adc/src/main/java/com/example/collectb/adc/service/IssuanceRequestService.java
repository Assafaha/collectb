package com.example.collectb.adc.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.entity.IssuanceRequest;
import com.example.collectb.adc.repository.IssuanceRequestRepository;

/**
 * Records issuance requests idempotently: the same key from the same actor for the same brand returns the same request,
 * even under concurrent retries; reusing the key with a different template or collector is rejected. Authorization of
 * the caller is the issuing command's job, not this service's.
 */
@Service
public class IssuanceRequestService {

	public static final int MAX_KEY_LENGTH = 100;

	/** The request and whether it already existed (a replay) or was just created. */
	public record Registration(IssuanceRequest request, boolean replay) {
	}

	private final IssuanceRequestRepository repository;

	public IssuanceRequestService(IssuanceRequestRepository repository) {
		this.repository = repository;
	}

	/** What was asked for under a key before; empty if nothing was. */
	@Transactional(readOnly = true)
	public Optional<IssuanceRequest> find(UUID brandId, UUID requestedByUserId, String idempotencyKey, UUID templateId,
			UUID collectorId) {
		String key = key(idempotencyKey);
		Optional<IssuanceRequest> request = repository.findByBrandIdAndRequestedByUserIdAndIdempotencyKey(brandId,
				requestedByUserId, key);
		if (request.isPresent() && !request.get().getFingerprint().equals(fingerprint(templateId, collectorId))) {
			throw new IdempotencyKeyConflictException(key);
		}
		return request;
	}

	@Transactional
	public Registration register(UUID brandId, UUID requestedByUserId, String idempotencyKey, UUID templateId,
			UUID collectorId) {
		String key = key(idempotencyKey);
		String fingerprint = fingerprint(templateId, collectorId);
		boolean created = repository.insertIfAbsent(UUID.randomUUID(), brandId, requestedByUserId, key, templateId,
				collectorId, fingerprint) == 1;
		IssuanceRequest request = repository
				.findByBrandIdAndRequestedByUserIdAndIdempotencyKey(brandId, requestedByUserId, key).orElseThrow();
		if (!request.getFingerprint().equals(fingerprint)) {
			throw new IdempotencyKeyConflictException(key);
		}
		return new Registration(request, !created);
	}

	private static String key(String idempotencyKey) {
		String key = idempotencyKey == null ? "" : idempotencyKey.trim();
		if (key.isEmpty() || key.length() > MAX_KEY_LENGTH) {
			throw new IllegalArgumentException("idempotencyKey must be 1 to " + MAX_KEY_LENGTH + " characters");
		}
		return key;
	}

	private static String fingerprint(UUID templateId, UUID collectorId) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256")
					.digest((templateId + "|" + collectorId).getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
