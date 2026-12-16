package com.example.collectb.commerce.service;

import java.util.UUID;

public record AuthorizeCommand(UUID attemptId, UUID orderId, long amountMinor, String currency,
		String idempotencyKey) {
}
