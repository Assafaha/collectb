package com.example.collectb.commerce.service;

import java.util.UUID;

import com.example.collectb.commerce.model.PaymentEventType;

/** A verified provider event. {@code merchantReference} is our attempt id, echoed back. */
public record PaymentEvent(String provider, String eventId, String providerRef, UUID merchantReference,
		PaymentEventType type, long amountMinor, String currency) {
}
