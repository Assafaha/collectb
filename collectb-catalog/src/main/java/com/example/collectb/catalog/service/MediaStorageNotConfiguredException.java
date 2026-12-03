package com.example.collectb.catalog.service;

/** No {@link MediaStoragePort} adapter is configured, so media cannot be verified and nothing is registered. */
public class MediaStorageNotConfiguredException extends MediaStorageException {

	public MediaStorageNotConfiguredException() {
		super("Media storage is not configured");
	}
}
