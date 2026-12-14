package com.example.collectb.purchase.web;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Limits how often one account may start or pay for a checkout, which failed attempts would otherwise do without limit.
 * Development shortcut: the count is in this process only; PK-62 owns the fuller limits.
 */
@Component
class PurchaseRateLimiter {

	private static final Duration WINDOW = Duration.ofMinutes(1);
	private static final int PRUNE_ABOVE = 10_000;

	private record Window(Instant start, int count) {
	}

	private final Map<UUID, Window> windows = new ConcurrentHashMap<>();
	private final int limit;

	PurchaseRateLimiter(@Value("${collectb.commerce.api.requests-per-minute:20}") int limit) {
		this.limit = limit;
	}

	boolean allow(UUID userId) {
		Instant now = Instant.now();
		if (windows.size() > PRUNE_ABOVE) {
			windows.values().removeIf(window -> window.start().plus(WINDOW).isBefore(now));
		}
		return windows.compute(userId, (id, window) -> window == null || !window.start().plus(WINDOW).isAfter(now)
				? new Window(now, 1)
				: new Window(window.start(), Math.min(window.count() + 1, limit + 1))).count() <= limit;
	}
}
