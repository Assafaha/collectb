package com.example.collectb.identity.security;

import static com.example.collectb.identity.security.SignInLimit.Decision.CHECK;
import static com.example.collectb.identity.security.SignInLimit.Decision.FIRST_REFUSED;
import static com.example.collectb.identity.security.SignInLimit.Decision.REFUSED;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class SignInLimitTest {

	private static final String PUBLIC = "203.0.113.7";

	private Instant now = Instant.parse("2026-01-01T00:00:00Z");
	private final SignInLimit limit = new SignInLimit(((InstantSource) () -> now).withZone(ZoneOffset.UTC));

	@Test
	void pausesGrowUpToFifteenMinutesAndTriesDuringOneDoNotExtendIt() {
		for (int minutes : new int[] { 1, 2, 4, 8, 15, 15 }) {
			useUpTries("a@example.com");
			now = now.plus(Duration.ofMinutes(minutes)).minusSeconds(1);
			assertThat(limit.attempt("a@example.com", null)).as("%d minutes", minutes).isEqualTo(FIRST_REFUSED);
			assertThat(limit.attempt("a@example.com", null)).isEqualTo(REFUSED);
			now = now.plusSeconds(1);
		}
		assertThat(limit.attempt("a@example.com", null)).isEqualTo(CHECK);
	}

	@Test
	void theRightPasswordStartsAfreshAndSoDoesADayWithoutTries() {
		useUpTries("a@example.com");
		now = now.plus(Duration.ofMinutes(1));
		assertThat(limit.attempt("a@example.com", null)).isEqualTo(CHECK);
		limit.succeeded("a@example.com", null);
		useUpTries("a@example.com");
		now = now.plus(Duration.ofMinutes(1)); // the first pause again, not the second
		assertThat(limit.attempt("a@example.com", null)).isEqualTo(CHECK);

		now = now.plus(SignInLimit.FORGET).plusSeconds(1);
		useUpTries("a@example.com");
		now = now.plus(Duration.ofMinutes(1));
		assertThat(limit.attempt("a@example.com", null)).isEqualTo(CHECK);
	}

	@Test
	void anOutageDoesNotCountAsAWrongPassword() {
		for (int i = 0; i < SignInLimit.TRIES * 3; i++) {
			assertThat(limit.attempt("a@example.com", null)).isEqualTo(CHECK);
			limit.takeBack("a@example.com", null);
		}
		for (int i = 0; i < SignInLimit.TRIES; i++) {
			assertThat(limit.attempt("a@example.com", null)).isEqualTo(CHECK);
		}
		limit.takeBack("a@example.com", null); // the one that started the pause
		assertThat(limit.attempt("a@example.com", null)).isEqualTo(CHECK);
		assertThat(limit.attempt("a@example.com", null)).isEqualTo(FIRST_REFUSED);
	}

	@Test
	void anotherSpellingIsTheSameAccountAndAnotherAccountIsNotAffected() {
		useUpTries("a@example.com");
		assertThat(limit.attempt(" A@Example.COM ", null)).isEqualTo(FIRST_REFUSED);
		assertThat(limit.attempt("b@example.com", null)).isEqualTo(CHECK);
	}

	@Test
	void manyAtOnceGetNoMoreTriesThanOneAfterAnother() {
		long checked = IntStream.range(0, 200).parallel()
				.filter(i -> limit.attempt("a@example.com", null) == CHECK).count();
		assertThat(checked).isEqualTo(SignInLimit.TRIES);
	}

	@Test
	void anAddressIsStoppedOverAllAccountsUntilItsWindowPassesAndRightPasswordsDoNotCount() {
		for (int i = 0; i < SignInLimit.PER_ADDRESS; i++) {
			assertThat(limit.attempt("good" + i, PUBLIC)).isEqualTo(CHECK);
			limit.succeeded("good" + i, PUBLIC);
		}
		for (int i = 0; i < SignInLimit.PER_ADDRESS; i++) {
			assertThat(limit.attempt("wrong" + i, PUBLIC)).isEqualTo(CHECK);
		}
		assertThat(limit.attempt("other", PUBLIC)).isEqualTo(FIRST_REFUSED);
		assertThat(limit.attempt("other", "203.0.113.8")).isEqualTo(CHECK);
		now = now.plus(SignInLimit.ADDRESS_WINDOW);
		assertThat(limit.attempt("another", PUBLIC)).isEqualTo(CHECK);
	}

	@Test
	void aProxyInFrontOfEverybodyIsNotAnAddressToLimit() {
		for (String proxy : new String[] { "127.0.0.1", "10.0.0.2", "172.17.0.1", "192.168.1.1", "::1", "fd00::1",
				"fe80::1", "0:0:0:0:0:0:0:1", "localhost", "", null }) {
			assertThat(SignInLimit.publicNetwork(proxy)).as(String.valueOf(proxy)).isNull();
		}
		assertThat(SignInLimit.publicNetwork("2001:db8:1:2::5")).isNotNull()
				.isEqualTo(SignInLimit.publicNetwork("2001:db8:1:2:ffff::9"))
				.isNotEqualTo(SignInLimit.publicNetwork("2001:db8:1:3::5"));
	}

	private void useUpTries(String name) {
		for (int i = 0; i < SignInLimit.TRIES; i++) {
			assertThat(limit.attempt(name, null)).isEqualTo(CHECK);
		}
	}
}
