package com.example.collectb.catalog.service;

/** The object name or key is malformed, or the key belongs to another brand. */
public class InvalidMediaObjectKeyException extends IllegalArgumentException {

	public InvalidMediaObjectKeyException(String message) {
		super(message);
	}
}
