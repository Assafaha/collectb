package com.example.collectb.catalog.service;

import java.net.URI;
import java.time.Instant;
import java.util.Map;

/**
 * Permission to upload exactly one object directly to storage. The caller must send {@code requiredHeaders}
 * unchanged; the signed length, content type and SHA-256 make the storage itself reject a different upload.
 * {@code uploadUrl} is a bearer credential until {@code expiresAt}: it must never be logged.
 *
 * @param storageUri  canonical URI to pass to media registration after the upload
 * @param deliveryUri public delivery (CDN) URL, or {@code null} if the storage has none
 */
public record MediaUploadTicket(String objectKey, URI storageUri, URI deliveryUri, URI uploadUrl, String method,
		Map<String, String> requiredHeaders, Instant expiresAt) {

	@Override
	public String toString() {
		return "MediaUploadTicket[objectKey=" + objectKey + ", expiresAt=" + expiresAt + "]";
	}
}
