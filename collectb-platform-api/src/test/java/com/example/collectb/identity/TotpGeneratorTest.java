package com.example.collectb.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.OptionalLong;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.example.collectb.identity.service.MfaSecretCipher;
import com.example.collectb.identity.service.TotpGenerator;

/** RFC 6238 test vectors, the step rules of a code, and the cipher and its key guard. */
class TotpGeneratorTest {

	private static final byte[] RFC_SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
	private static final String DEV_KEY = "ZGV2LW9ubHktbWZhLWtleS0zMi1ieXRlcy1sb25nISE=";

	@Test
	void matchesTheRfc6238VectorsForSha1() {
		long[][] seconds = { { 59, 94287082 }, { 1111111109, 7081804 }, { 1111111111, 14050471 },
				{ 1234567890, 89005924 }, { 2000000000, 69279037 }, { 20000000000L, 65353130 } };
		for (long[] vector : seconds) {
			long step = TotpGenerator.stepAt(Instant.ofEpochSecond(vector[0]));
			assertThat(Integer.parseInt(TotpGenerator.code(RFC_SECRET, step, 8))).as("t=" + vector[0]).isEqualTo((int) vector[1]);
		}
	}

	@Test
	void sixDigitCodesAreTheLastSixOfTheVector() {
		assertThat(TotpGenerator.code(RFC_SECRET, TotpGenerator.stepAt(Instant.ofEpochSecond(59)))).isEqualTo("287082");
	}

	@Test
	void acceptsOneStepEitherSideAndOnlyAStepNotUsedBefore() {
		long now = 1000;
		String code = TotpGenerator.code(RFC_SECRET, now);

		assertThat(TotpGenerator.matchingStep(RFC_SECRET, code, now, null)).isEqualTo(OptionalLong.of(now));
		assertThat(TotpGenerator.matchingStep(RFC_SECRET, code, now + 1, null)).isEqualTo(OptionalLong.of(now));
		assertThat(TotpGenerator.matchingStep(RFC_SECRET, code, now + 2, null)).isEmpty();
		assertThat(TotpGenerator.matchingStep(RFC_SECRET, code, now, now)).as("used before").isEmpty();
		assertThat(TotpGenerator.matchingStep(RFC_SECRET, "12345", now, null)).isEmpty();
		assertThat(TotpGenerator.matchingStep(RFC_SECRET, null, now, null)).isEmpty();
	}

	@Test
	void base32IsTheOneAuthenticatorAppsRead() {
		assertThat(TotpGenerator.base32("12345678901234567890".getBytes(StandardCharsets.US_ASCII)))
				.isEqualTo("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
	}

	@Test
	void aSealedSecretOpensOnlyForItsOwnCredentialAndUser() {
		MfaSecretCipher cipher = new MfaSecretCipher(new MockEnvironment(), DEV_KEY);
		UUID credential = UUID.randomUUID();
		UUID user = UUID.randomUUID();
		String sealed = cipher.seal(credential, user, RFC_SECRET);

		assertThat(sealed).doesNotContain("GEZD");
		assertThat(cipher.open(credential, user, sealed)).isEqualTo(RFC_SECRET);
		assertThatThrownBy(() -> cipher.open(UUID.randomUUID(), user, sealed)).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> cipher.open(credential, UUID.randomUUID(), sealed)).isInstanceOf(IllegalStateException.class);
		String tampered = sealed.substring(0, sealed.length() - 4) + (sealed.endsWith("AAAA") ? "BBBB" : "AAAA");
		assertThatThrownBy(() -> cipher.open(credential, user, tampered)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void theKeyMustBeSetAndThePublicDevelopmentKeyIsRefusedInProduction() {
		MockEnvironment production = new MockEnvironment();
		production.setActiveProfiles("production");

		assertThatThrownBy(() -> new MfaSecretCipher(new MockEnvironment(), "")).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> new MfaSecretCipher(new MockEnvironment(), "c2hvcnQ=")).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> new MfaSecretCipher(production, DEV_KEY)).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("production");
		new MfaSecretCipher(production, java.util.Base64.getEncoder().encodeToString(new byte[32]));
	}
}
