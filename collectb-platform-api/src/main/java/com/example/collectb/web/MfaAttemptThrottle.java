package com.example.collectb.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Limits how often codes can be submitted to {@code /mfa} from one session and from one address (M-07), on top of the
 * per-user lock. Counts are per application instance and in memory; behind a proxy the address is the proxy's unless
 * forwarded headers are configured.
 */
@Component
public class MfaAttemptThrottle {

	static final int PER_SESSION = 10;
	static final int PER_ADDRESS = 50;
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
	public boolean allow(String sessionId, String address) {
		Instant now = clock.instant();
		if (counts.size() > PURGE_ABOVE) {
			counts.values().removeIf(count -> expired(count, now));
		}
		// both are counted, so a refused session still uses up the address
		boolean session = count("s:" + sessionId, now) <= PER_SESSION;
		boolean from = count("a:" + address, now) <= PER_ADDRESS;
		return session && from;
	}

	private int count(String key, Instant now) {
		return counts.compute(key, (k, count) -> count == null || expired(count, now) ? new Count(now, 1)
				: new Count(count.started(), count.attempts() + 1)).attempts();
	}

	private static boolean expired(Count count, Instant now) {
		return !count.started().plus(WINDOW).isAfter(now);
	}
}
