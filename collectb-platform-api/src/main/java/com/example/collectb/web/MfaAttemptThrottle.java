package com.example.collectb.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.example.collectb.identity.security.SignInLimit;

/**
 * Limits how often one user can submit codes to {@code /mfa}, and how often one address can (M-07), on top of the
 * per-user factor lock. Counts are per application instance and in memory. Behind the portal proxies every user has
 * the proxy's address until {@code collectb.web.trusted-proxies} names them, which has conditions (SEC-06), so the address limit is only a high
 * backstop, and a user who is over their own limit does not use it up.
 */
@Component
public class MfaAttemptThrottle {

	static final int PER_USER = 10;
	static final int PER_ADDRESS = 1000;
	static final Duration WINDOW = Duration.ofMinutes(5);
	private static final int PURGE_ABOVE = 10_000;

	private record Count(Instant started, int attempts) {
	}

	private final Map<String, Count> counts = new ConcurrentHashMap<>();
	private final Clock clock;

	@Autowired
	public MfaAttemptThrottle() {
		this(Clock.systemUTC());
	}

	MfaAttemptThrottle(Clock clock) {
		this.clock = clock;
	}

	/** Counts one attempt; false when either limit is used up for the current window. */
	public boolean allow(UUID userId, String address) {
		Instant now = clock.instant();
		if (counts.size() > PURGE_ABOVE) {
			counts.values().removeIf(count -> expired(count, now));
		}
		return count("u:" + userId, now) <= PER_USER && count("a:" + SignInLimit.network(address), now) <= PER_ADDRESS;
	}

	private int count(String key, Instant now) {
		return counts.compute(key, (k, count) -> count == null || expired(count, now) ? new Count(now, 1)
				: new Count(count.started(), count.attempts() + 1)).attempts();
	}

	private static boolean expired(Count count, Instant now) {
		return !count.started().plus(WINDOW).isAfter(now);
	}
}
