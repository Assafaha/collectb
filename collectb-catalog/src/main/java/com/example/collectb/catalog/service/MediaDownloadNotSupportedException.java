package com.example.collectb.catalog.service;

/** The configured media storage cannot issue a browser-readable URL for this object (dev adapter, external ref). */
public class MediaDownloadNotSupportedException extends MediaStorageException {
	public MediaDownloadNotSupportedException() {
		super("The configured media storage cannot provide a viewing URL for this media asset");
	}
}
