package com.example.collectb.commerce.service;

import java.time.Instant;
import java.util.UUID;

/** A block rule as an admin sees it. */
public record PurchaseBlockRuleView(UUID ruleId, String country, String region, String note, Instant createdAt) {
}
