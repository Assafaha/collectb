package com.example.collectb.collector.service;

/** The reason for an admin status change is missing or too long (HTTP 400). */
public class InvalidStatusChangeReasonException extends RuntimeException {

	public InvalidStatusChangeReasonException(String message) {
		super(message);
	}
}
