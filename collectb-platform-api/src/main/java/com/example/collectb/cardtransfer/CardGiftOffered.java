package com.example.collectb.cardtransfer;

import java.util.UUID;

/** Event {@code card.gift-offered} v1: a collector was offered a card. Names no collector; the offer does. */
public record CardGiftOffered(UUID giftId) {
}
