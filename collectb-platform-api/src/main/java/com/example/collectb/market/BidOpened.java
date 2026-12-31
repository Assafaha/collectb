package com.example.collectb.market;

import java.util.UUID;

/** Event {@code bid.opened} v1. Only the id: who may be told is worked out when it is read, never stored. */
public record BidOpened(UUID bidId) {
}
