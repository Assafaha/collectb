package com.example.collectb.commerce.model;

/** Life of a purchase order. HELD and PAYMENT_PENDING are the open states, which keep serials reserved. */
public enum OrderStatus {
	HELD, PAYMENT_PENDING, PAID, FULFILLED, EXPIRED, FAILED, CANCELLED, REFUND_PENDING, REFUNDED;

	public boolean isOpen() {
		return this == HELD || this == PAYMENT_PENDING;
	}

	/** Ended without a sale: the reservation has been given back. */
	public boolean isReleased() {
		return this == EXPIRED || this == FAILED || this == CANCELLED;
	}
}
