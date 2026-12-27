package com.example.collectb.commerce.service;

/** No money was sent. The message is a sentence for the seller. */
public class NoSellerPayoutException extends RuntimeException {

	NoSellerPayoutException(String message) {
		super(message);
	}
}
