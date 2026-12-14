package com.example.collectb.purchase.web;

import java.util.UUID;

/** The pack to buy. Who buys is taken from the token, never from the request. */
public record CheckoutRequest(UUID packDefinitionId) {
}
