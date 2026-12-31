package com.example.collectb.identity.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Limits registrations per address (SEC-10). A registration tells whether an e-mail address has an account until
 * addresses are confirmed by e-mail (SEC-07); this limits how many one can test, and how many accounts one can make.
 *
 * <p>Every attempt counts, whatever comes of it. Like {@link SignInLimit} it leaves private addresses alone, because a
 * proxy there stands for everybody behind it, and its counts are in memory. A proxy with a public address must be named
 * in {@code collectb.web.trusted-proxies} (SEC-06), or all visitors together get one limit.
 */
@Component
public class RegistrationLimit {

	private static final Logger log = LoggerFactory.getLogger(RegistrationLimit.class);

	/** Enough for a household, an office or a small event behind one address. */
	static final int PER_ADDRESS = 30;
	static final Duration WINDOW = Duration.ofHours(1);

	private record Window(Instant started, int attempts) {
	}

	private final Map<String, Window> networks = SignInLimit.bounded();
	private final Clock clock;

	@Autowired
	public RegistrationLimit() {
		this(Clock.systemUTC());
	}

	RegistrationLimit(Clock clock) {
		this.clock = clock;
	}

	/** Counts an attempt; false when there were too many from this address. */
	public boolean allows(String address) {
		String network = SignInLimit.publicNetwork(address);
		if (network == null) {
			return true;
		}
		Instant now = clock.instant();
		synchronized (this) {
			Window window = networks.get(network);
			if (window == null || !window.started().plus(WINDOW).isAfter(now)) {
				window = new Window(now, 0);
			}
			if (window.attempts() >= PER_ADDRESS) { // does not make the wait longer
				if (window.attempts() == PER_ADDRESS) {
					log.warn("Registrations refused: too many from one address"); // once, or trying would fill the log
					networks.put(network, new Window(window.started(), PER_ADDRESS + 1));
				}
				return false;
			}
			networks.put(network, new Window(window.started(), window.attempts() + 1));
			return true;
		}
	}
}
