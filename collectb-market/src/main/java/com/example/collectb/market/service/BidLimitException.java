package com.example.collectb.market.service;

/** The collector has too many bids. The message is a sentence for them. */
public class BidLimitException extends RuntimeException {

	BidLimitException(String message) {
		super(message);
	}
}
