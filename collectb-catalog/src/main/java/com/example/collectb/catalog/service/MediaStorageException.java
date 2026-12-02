package com.example.collectb.catalog.service;

/** An I/O or provider failure while using media storage. */
public class MediaStorageException extends RuntimeException {

	public MediaStorageException(String message) {
		super(message);
	}

	public MediaStorageException(String message, Throwable cause) {
		super(message, cause);
	}
}
