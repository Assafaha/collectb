package com.example.collectb.cardtransfer;

import java.util.UUID;

import com.example.collectb.outbox.model.EventType;

/** Event {@code card.transferred} v1: one card changed hands in the ledger. Names no collector. */
public record CardTransferred(UUID adcId, UUID transferId) {

	public static final EventType TYPE = new EventType("card.transferred", 1);
}
