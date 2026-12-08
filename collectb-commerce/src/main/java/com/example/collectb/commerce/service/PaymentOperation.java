package com.example.collectb.commerce.service;

import java.util.UUID;

/** A capture, void or full refund of an authorized payment. */
public record PaymentOperation(UUID attemptId, String providerRef, long amountMinor, String currency,
		String idempotencyKey) {
}
