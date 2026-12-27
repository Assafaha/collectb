package com.example.collectb.adc.service;

/** The sender has reached a limit on offers. The message is for them. */
public class TooManyOpenGiftsException extends RuntimeException {

	public TooManyOpenGiftsException(String message) {
		super(message);
	}
}
