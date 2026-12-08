package com.example.collectb.commerce.service;

import java.util.UUID;

import com.example.collectb.commerce.model.EventOutcome;

public record EventResult(EventOutcome outcome, UUID transactionId, UUID attemptId) {
}
