package com.example.collectb.commerce.service;

import java.util.UUID;

public record OpenedSale(UUID transactionId, UUID attemptId, long amountMinor, String currency) {
}
