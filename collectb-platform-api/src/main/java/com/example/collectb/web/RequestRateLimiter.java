package com.example.collectb.web;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Limits how often one account may do something in a minute. Development shortcut: the count is in this process only;
 * PK-62 owns the fuller limits.
 */
public class RequestRateLimiter {

	private static final Duration WINDOW = Duration.ofMinutes(1);
	private static final int PRUNE_ABOVE = 10_000;

	private record Window(Instant start, int count) {
	}

	private final Map<UUID, Window> windows = new ConcurrentHashMap<>();
	private final int limit;

	public RequestRateLimiter(int limit) {
		this.limit = limit;
	}

	public boolean allow(UUID userId) {
		Instant now = Instant.now();
		if (windows.size() > PRUNE_ABOVE) {
			windows.values().removeIf(window -> window.start().plus(WINDOW).isBefore(now));
		}
		return windows.compute(userId, (id, window) -> window == null || !window.start().plus(WINDOW).isAfter(now)
				? new Window(now, 1)
				: new Window(window.start(), Math.min(window.count() + 1, limit + 1))).count() <= limit;
	}
}
