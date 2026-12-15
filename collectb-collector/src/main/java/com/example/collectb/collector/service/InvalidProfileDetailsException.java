package com.example.collectb.collector.service;

/** The birth date, country or region a collector sent is not acceptable. The message is safe to show them. */
public class InvalidProfileDetailsException extends RuntimeException {

	public InvalidProfileDetailsException(String message) {
		super(message);
	}
}
