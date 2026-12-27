package com.example.collectb.market;

import org.springframework.http.HttpStatus;

/** Why a bid, an answer or a sale cannot go on. The message is a fixed sentence for the collector. */
public class MarketException extends RuntimeException {

	private final HttpStatus status;

	private MarketException(HttpStatus status, String message) {
		super(message);
		this.status = status;
	}

	public HttpStatus status() {
		return status;
	}

	static MarketException unknownCard() {
		return new MarketException(HttpStatus.NOT_FOUND, "This card is not in the catalog.");
	}

	/** The same for an unknown bid, someone else's, and one the collector has no card for. */
	static MarketException bidNotFound() {
		return new MarketException(HttpStatus.NOT_FOUND, "Bid not found");
	}

	static MarketException answerNotFound() {
		return new MarketException(HttpStatus.NOT_FOUND, "Answer not found");
	}

	static MarketException bidClosed() {
		return new MarketException(HttpStatus.CONFLICT, "This bid is no longer open.");
	}

	/** Says no more: why is about the seller or their card. */
	static MarketException answerGone() {
		return new MarketException(HttpStatus.CONFLICT, "This card cannot be bought any more. Choose another answer.");
	}

	static MarketException beingBought() {
		return new MarketException(HttpStatus.CONFLICT, "The buyer has chosen this answer.");
	}

	static MarketException answeredAlready() {
		return new MarketException(HttpStatus.CONFLICT, "You already answered this bid. Take that answer back first.");
	}

	static MarketException chargeChanged() {
		return new MarketException(HttpStatus.CONFLICT, "What you would receive has changed. Check it and answer again.");
	}

	static MarketException keyConflict() {
		return new MarketException(HttpStatus.CONFLICT, "This Idempotency-Key was already used for another bid");
	}

	static MarketException invalid(String message) {
		return new MarketException(HttpStatus.BAD_REQUEST, message);
	}
}
