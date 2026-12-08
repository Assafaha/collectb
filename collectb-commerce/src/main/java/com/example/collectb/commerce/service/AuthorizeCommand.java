package com.example.collectb.commerce.service;

import java.util.UUID;

public record AuthorizeCommand(UUID attemptId, long amountMinor, String currency, String idempotencyKey) {
}
