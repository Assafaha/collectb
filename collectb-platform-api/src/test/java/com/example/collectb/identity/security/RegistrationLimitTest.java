package com.example.collectb.identity.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class RegistrationLimitTest {

	private Instant now = Instant.parse("2026-12-31T10:00:00Z");
	private final RegistrationLimit limit = new RegistrationLimit(new Clock() {
		@Override
		public Instant instant() {
			return now;
		}

		@Override
		public ZoneOffset getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(java.time.ZoneId zone) {
			return this;
		}
	});

	@Test
	void anAddressGetsSoManyAnHourAndOthersAreNotAffected() {
		use("198.51.100.7");
		assertThat(limit.allows("198.51.100.7")).isFalse();
		assertThat(limit.allows("198.51.100.8")).isTrue();
		now = now.plus(RegistrationLimit.WINDOW).minusSeconds(1);
		assertThat(limit.allows("198.51.100.7")).isFalse();
		now = now.plusSeconds(1); // trying meanwhile did not make it longer
		assertThat(limit.allows("198.51.100.7")).isTrue();
	}

	@Test
	void oneHouseholdIsOneAddressAndPrivateOnesAreNotLimited() {
		use("2001:db8:1:2::1");
		assertThat(limit.allows("2001:db8:1:2:ffff::9")).isFalse();
		assertThat(limit.allows("2001:db8:1:3::1")).isTrue();
		use("100.128.0.1");
		assertThat(limit.allows("100.128.0.1")).isFalse();
		for (String address : new String[] { "10.0.0.1", "127.0.0.1", "100.64.0.1", "100.127.255.254", null }) {
			use(address);
			assertThat(limit.allows(address)).isTrue();
		}
	}

	private void use(String address) {
		for (int i = 0; i < RegistrationLimit.PER_ADDRESS; i++) {
			assertThat(limit.allows(address)).isTrue();
		}
	}
}
