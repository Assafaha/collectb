package com.example.collectb.collector.web;

/** Body of the admin suspend/reinstate/close calls. The reason is required, trimmed and at most 1000 characters. */
public record CollectorStatusChangeRequest(String reason) {
}
