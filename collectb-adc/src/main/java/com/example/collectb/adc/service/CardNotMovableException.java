package com.example.collectb.adc.service;

/** The card is the collector's, but cannot be promised or moved now. The message is a sentence for its owner. */
public class CardNotMovableException extends RuntimeException {

	private CardNotMovableException(String message) {
		super(message);
	}

	static CardNotMovableException reserved() {
		return new CardNotMovableException("This card is already offered to someone.");
	}

	/** For a card its owner wants to sell: on offer to someone, still being confirmed, or held. */
	public static CardNotMovableException busy() {
		return new CardNotMovableException("This card cannot be sold right now.");
	}

	static CardNotMovableException confirming() {
		return new CardNotMovableException("This card is still being confirmed. You can send it once that is done.");
	}

	/** Frozen, revoked, or its pack's payment went back. */
	public static CardNotMovableException held() {
		return new CardNotMovableException("This card cannot be sent. Contact support.");
	}
}
