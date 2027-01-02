package com.example.collectb.adc.service;

/** No such card in this collector's collection. The same for a foreign, sealed and made-up card, so it reveals nothing. */
public class CardNotFoundException extends RuntimeException {

	public CardNotFoundException() {
		super("Card not found");
	}
}
