package com.example.collectb.blockchain.model;

/**
 * How far an observed event is: {@link #CONFIRMING} seen with fewer confirmations than the required N, {@link #CONFIRMED}
 * at least N (D-03; observed and finalized are not separate here), {@link #REVERTED} dropped by a reorganisation. A
 * REVERTED report after CONFIRMED (a reorganisation deeper than N) is a mismatch that reconciliation flags; it never
 * silently moves a confirmed mint back.
 */
public enum ChainEventState {
	CONFIRMING, CONFIRMED, REVERTED
}
