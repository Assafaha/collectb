package com.example.collectb.catalog.service;

import java.net.URI;

/**
 * An object in media storage. {@code sha256} is set by {@code store}; {@code stat} leaves it {@code null}
 * (use {@link MediaStoragePort#checksum}). {@code contentType} is {@code null} when the adapter does not track it.
 */
public record StoredObject(String objectKey, URI storageUri, long sizeBytes, String sha256, String contentType) {
}
