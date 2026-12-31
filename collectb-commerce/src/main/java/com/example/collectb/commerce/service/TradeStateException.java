package com.example.collectb.commerce.service;

/** What was asked is no longer possible. The message is a sentence for the buyer. */
public class TradeStateException extends RuntimeException {

	TradeStateException(String message) {
		super(message);
	}
}
