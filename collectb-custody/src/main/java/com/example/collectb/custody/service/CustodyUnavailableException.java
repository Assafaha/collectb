package com.example.collectb.custody.service;

/** The provider could not be reached or has not decided yet. The operation may be retried with the same key. */
public class CustodyUnavailableException extends CustodyException {

	private static final long serialVersionUID = 1L;

	public CustodyUnavailableException(String message) {
		super(message);
	}
}
