package com.example.collectb.catalog.service;

/** The configured media storage cannot issue direct-upload tickets (for example the development adapter). */
public class MediaUploadNotSupportedException extends MediaStorageException {

	public MediaUploadNotSupportedException() {
		super("The configured media storage does not support direct uploads");
	}
}
