package com.example.collectb.cardmetadata;

import java.io.ByteArrayInputStream;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.example.collectb.adc.service.CardMetadataStore;
import com.example.collectb.catalog.service.MediaStoragePort;
import com.example.collectb.catalog.service.StoredObject;

/** Keeps card metadata files in the brand's private area of the media storage (CAT-09). */
@Component
class CardMetadataStoreAdapter implements CardMetadataStore {

	private static final long MAX_BYTES = 256L * 1024;

	private final ObjectProvider<MediaStoragePort> storage;

	CardMetadataStoreAdapter(ObjectProvider<MediaStoragePort> storage) {
		this.storage = storage;
	}

	/** Without a configured storage a file cannot be written, so the card waits (and the stuck alert fires). */
	private MediaStoragePort storage() {
		return storage.getIfAvailable(() -> {
			throw new IllegalStateException("No media storage is configured");
		});
	}

	@Override
	public Stored put(UUID brandId, String name, byte[] bytes) {
		StoredObject stored = storage().storePrivate(brandId, name, "application/json", new ByteArrayInputStream(bytes),
				MAX_BYTES);
		return new Stored(stored.objectKey(), stored.sha256(), stored.sizeBytes());
	}

	@Override
	public byte[] read(UUID brandId, String key) {
		return storage().readPrivate(brandId, key, MAX_BYTES);
	}
}
