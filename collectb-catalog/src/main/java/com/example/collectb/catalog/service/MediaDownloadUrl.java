package com.example.collectb.catalog.service;

import java.net.URI;
import java.time.Instant;

/**
 * A URL a browser can use to display one stored object until {@code expiresAt}. For private storage it is a
 * bearer credential (a presigned GET) and must never be logged.
 */
public record MediaDownloadUrl(URI url, Instant expiresAt) {

	@Override
	public String toString() {
		return "MediaDownloadUrl[expiresAt=" + expiresAt + "]";
	}
}
