package com.example.collectb.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class MfaAttemptThrottleTest {

	private Instant now = Instant.parse("2026-01-01T00:00:00Z");

	private final MfaAttemptThrottle throttle = new MfaAttemptThrottle(new Clock() {
		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	});

	@Test
	void aUserIsStoppedAtTheirLimitUntilTheWindowPasses() {
		UUID user = UUID.randomUUID();
		for (int i = 0; i < MfaAttemptThrottle.PER_USER; i++) {
			assertThat(throttle.allow(user, "10.0.0.1")).isTrue();
		}
		assertThat(throttle.allow(user, "10.0.0.1")).isFalse();

		now = now.plus(MfaAttemptThrottle.WINDOW);
		assertThat(throttle.allow(user, "10.0.0.1")).isTrue();
	}

	@Test
	void oneUserCannotUseUpTheSharedAddressForOthers() {
		UUID noisy = UUID.randomUUID();
		for (int i = 0; i < MfaAttemptThrottle.PER_ADDRESS * 2; i++) {
			throttle.allow(noisy, "10.0.0.2");
		}
		assertThat(throttle.allow(UUID.randomUUID(), "10.0.0.2")).isTrue();
	}

	@Test
	void oneHouseholdsIpv6AddressesShareTheLimit() {
		for (int i = 0; i < MfaAttemptThrottle.PER_ADDRESS; i++) {
			assertThat(throttle.allow(UUID.randomUUID(), "2001:db8:1:2::" + Integer.toHexString(i + 1))).isTrue();
		}
		assertThat(throttle.allow(UUID.randomUUID(), "2001:db8:1:2:ffff::1")).isFalse();
		assertThat(throttle.allow(UUID.randomUUID(), "2001:db8:1:3::1")).isTrue();
	}

	@Test
	void manyUsersFromOneAddressAreStoppedAtTheAddressLimit() {
		for (int i = 0; i < MfaAttemptThrottle.PER_ADDRESS; i++) {
			assertThat(throttle.allow(UUID.randomUUID(), "10.0.0.3")).isTrue();
		}
		assertThat(throttle.allow(UUID.randomUUID(), "10.0.0.3")).isFalse();
		assertThat(throttle.allow(UUID.randomUUID(), "10.0.0.4")).isTrue();
	}
}
