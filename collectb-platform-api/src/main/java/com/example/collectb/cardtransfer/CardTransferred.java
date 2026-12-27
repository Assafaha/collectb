package com.example.collectb.cardtransfer;

import java.util.UUID;

/** Event {@code card.transferred} v1: one card changed hands in the ledger. Names no collector. */
public record CardTransferred(UUID adcId, UUID transferId) {
}
