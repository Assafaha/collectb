package com.example.collectb.adc.service;

import java.util.UUID;

/**
 * Where card metadata files are kept (CAT-09). Implemented in platform-api over the Catalog's {@code MediaStoragePort},
 * so this module does not depend on storage. A file is written once, in an area that is never delivered publicly.
 */
public interface CardMetadataStore {

	/** Stores the bytes under a new key of the brand; the answer carries the SHA-256 the storage computed. */
	Stored put(UUID brandId, String name, byte[] bytes);

	/** The bytes of a stored file. */
	byte[] read(UUID brandId, String key);

	record Stored(String key, String sha256, long size) {
	}
}
