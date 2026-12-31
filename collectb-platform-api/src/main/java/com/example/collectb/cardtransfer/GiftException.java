package com.example.collectb.cardtransfer;

import org.springframework.http.HttpStatus;

/** Why an offer cannot be made or answered. The message is a fixed sentence for the collector. */
public class GiftException extends RuntimeException {

	private final HttpStatus status;

	private GiftException(HttpStatus status, String message) {
		super(message);
		this.status = status;
	}

	public HttpStatus status() {
		return status;
	}

	static GiftException notFound() {
		return new GiftException(HttpStatus.NOT_FOUND, "Offer not found");
	}

	static GiftException closed() {
		return new GiftException(HttpStatus.CONFLICT, "This offer is no longer open.");
	}

	/** Says no more: why is about the sender or their card. */
	static GiftException notReceivable() {
		return new GiftException(HttpStatus.CONFLICT, "This card cannot be received right now. Try again later.");
	}

	/** One answer for a code nobody has and one whose owner may not receive cards. */
	static GiftException recipient() {
		return new GiftException(HttpStatus.UNPROCESSABLE_CONTENT,
				"This code cannot receive cards. Check it with the person who gave it to you.");
	}

	static GiftException ownCode() {
		return new GiftException(HttpStatus.UNPROCESSABLE_CONTENT, "This is your own code. Enter the other collector's code.");
	}

	static GiftException keyConflict() {
		return new GiftException(HttpStatus.CONFLICT, "This Idempotency-Key was already used for another offer");
	}
}
