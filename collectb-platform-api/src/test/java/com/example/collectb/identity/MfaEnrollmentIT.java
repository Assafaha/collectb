package com.example.collectb.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.identity.service.MfaFactorService;
import com.example.collectb.identity.service.MfaFactorService.Verification;
import com.example.collectb.identity.service.MfaSecretCipher;
import com.example.collectb.identity.service.TotpGenerator;

/** M-01: a user's authenticator app is enrolled, confirmed, checked once per code, locked after guesses and disabled. */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class MfaEnrollmentIT {

	private static final String ME = "/api/v1/me/mfa";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private MfaFactorService mfa;
	@Autowired
	private MfaSecretCipher cipher;

	private UUID userId;
	private String token;

	@BeforeEach
	void register() throws Exception {
		String email = "mfa-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"%s\", \"displayName\": \"Mfa User\", \"password\": \"Abc12345!\"}".formatted(email)))
				.andExpect(status().isCreated());
		userId = jdbc.queryForObject("SELECT user_id FROM platform_user WHERE email = ?", UUID.class, email);
		token = login(email);
	}

	@Test
	void aNewUserHasNoAuthenticator() throws Exception {
		as(get(ME)).andExpect(status().isOk()).andExpect(jsonPath("$.enrolled").value(false));
		mockMvc.perform(get(ME)).andExpect(status().isUnauthorized());
	}

	@Test
	void enrollmentIsConfirmedWithACodeFromTheAppAndReturnsRecoveryCodesOnce() throws Exception {
		enrollAndConfirm();

		as(get(ME)).andExpect(jsonPath("$.enrolled").value(true)).andExpect(jsonPath("$.factorType").value("TOTP"))
				.andExpect(jsonPath("$.recoveryCodesRemaining").value(10));
		assertThat(jdbc.queryForObject("SELECT mfa_enabled FROM identity_credential WHERE user_id = ? "
				+ "AND credential_type = 'PASSWORD'", Boolean.class, userId)).isTrue();
	}

	@Test
	void theSecretIsSealedInTheDatabaseAndShownOnlyAtEnrollment(CapturedOutput output) throws Exception {
		String response = as(post(ME + "/totp/enrollment")).andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
				.andReturn().getResponse().getContentAsString();
		String secret = response.split("\"secretBase32\":\"")[1].split("\"")[0];
		assertThat(response).contains("otpauth://totp/").contains("issuer=Collectb");

		String stored = jdbc.queryForObject("SELECT secret_ciphertext FROM identity_credential WHERE user_id = ? "
				+ "AND credential_type = 'MFA_FACTOR'", String.class, userId);
		assertThat(stored).doesNotContain(secret).contains(":");
		assertThat(output.getAll()).doesNotContain(secret);
		as(get(ME)).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(secret))));
	}

	@Test
	void aWrongCodeLeavesTheEnrollmentPending() throws Exception {
		as(post(ME + "/totp/enrollment")).andExpect(status().isOk());

		confirm("000000").andExpect(status().isBadRequest());

		as(get(ME)).andExpect(jsonPath("$.enrolled").value(false));
		assertThat(factorStatus(userId)).isEqualTo("PENDING_VERIFICATION");
	}

	@Test
	void confirmingWithoutStartingIsRefused() throws Exception {
		confirm("123456").andExpect(status().isConflict());
	}

	@Test
	void aSecondEnrollmentIsRefusedWhileOneIsActive() throws Exception {
		enrollAndConfirm();

		as(post(ME + "/totp/enrollment")).andExpect(status().isConflict());
	}

	@Test
	void aCodeIsAcceptedOnce() throws Exception {
		byte[] secret = enrollAndConfirm();
		long next = TotpGenerator.stepAt(Instant.now()) + 1;
		String code = TotpGenerator.code(secret, next);

		assertThat(mfa.verify(userId, code)).isEqualTo(Verification.OK);
		assertThat(mfa.verify(userId, code)).as("the same code again").isEqualTo(Verification.INVALID);
	}

	@Test
	void aRecoveryCodeWorksOnce() throws Exception {
		enrollAndConfirm();
		String recovery = regenerateWithSecondFactor().get(0);

		assertThat(mfa.verify(userId, recovery)).isEqualTo(Verification.OK);
		assertThat(mfa.verify(userId, recovery)).isEqualTo(Verification.INVALID);
		as(get(ME)).andExpect(jsonPath("$.recoveryCodesRemaining").value(9));
		assertThat(jdbc.queryForList("SELECT payload::text FROM outbox_event WHERE event_type = "
				+ "'identity.mfa-recovery-code-used' AND aggregate_id = ?", String.class, userId)).singleElement()
				.satisfies(payload -> assertThat(fields(payload)).containsExactlyInAnyOrder("userId", "codesRemaining"));
	}

	@Test
	void fiveWrongCodesLockTheFactorAndACorrectCodeThenStillFails() throws Exception {
		byte[] secret = enrollAndConfirm();
		for (int i = 0; i < 5; i++) {
			assertThat(mfa.verify(userId, "000000")).isEqualTo(Verification.INVALID);
		}
		String good = TotpGenerator.code(secret, TotpGenerator.stepAt(Instant.now()) + 1);

		assertThat(mfa.verify(userId, good)).isEqualTo(Verification.LOCKED);

		jdbc.update("UPDATE identity_credential SET locked_until = now() - interval '1 second' WHERE user_id = ? "
				+ "AND credential_type = 'MFA_FACTOR'", userId);
		assertThat(mfa.verify(userId, good)).isEqualTo(Verification.OK);
	}

	@Test
	void eachFurtherLockLastsTwiceAsLongUntilACodeIsAccepted() throws Exception {
		byte[] secret = enrollAndConfirm();
		for (int lock = 1; lock <= 3; lock++) {
			for (int i = 0; i < 5; i++) {
				assertThat(mfa.verify(userId, "000000")).isEqualTo(Verification.INVALID);
			}
			assertThat(minutesLocked()).isEqualTo(15L << (lock - 1));
			jdbc.update("UPDATE identity_credential SET locked_until = now() - interval '1 second' WHERE user_id = ? "
					+ "AND credential_type = 'MFA_FACTOR'", userId);
		}
		assertThat(jdbc.queryForList("SELECT payload::text FROM outbox_event WHERE event_type = "
				+ "'identity.mfa-factor-locked' AND aggregate_id = ?", String.class, userId)).hasSize(3)
				.allSatisfy(payload -> assertThat(fields(payload)).containsExactlyInAnyOrder("userId", "lockCount",
						"lockMinutes"));

		assertThat(mfa.verify(userId, TotpGenerator.code(secret, TotpGenerator.stepAt(Instant.now()) + 1)))
				.isEqualTo(Verification.OK);
		assertThat(jdbc.queryForObject("SELECT lock_count FROM identity_credential WHERE user_id = ? "
				+ "AND credential_type = 'MFA_FACTOR'", Integer.class, userId)).isZero();
	}

	private long minutesLocked() {
		return jdbc.queryForObject("SELECT round(extract(epoch FROM locked_until - now()) / 60) FROM identity_credential "
				+ "WHERE user_id = ? AND credential_type = 'MFA_FACTOR'", Long.class, userId);
	}

	private static List<String> fields(String payload) {
		return java.util.regex.Pattern.compile("\"(\\w+)\"\\s*:").matcher(payload).results().map(m -> m.group(1)).toList();
	}

	@Test
	void sameCodeSubmittedTwiceAtOnceIsAcceptedOnce() throws Exception {
		byte[] secret = enrollAndConfirm();
		String code = TotpGenerator.code(secret, TotpGenerator.stepAt(Instant.now()) + 1);
		var pool = Executors.newFixedThreadPool(2);
		try {
			Callable<Verification> attempt = () -> mfa.verify(userId, code);
			var a = pool.submit(attempt);
			var b = pool.submit(attempt);
			assertThat(List.of(a.get(), b.get())).containsExactlyInAnyOrder(Verification.OK, Verification.INVALID);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void disablingAndReplacingRecoveryCodesNeedASecondFactor() throws Exception {
		enrollAndConfirm();

		as(delete(ME + "/totp")).andExpect(status().isForbidden());
		as(post(ME + "/recovery-codes")).andExpect(status().isForbidden());
		assertThat(regenerateWithSecondFactor()).hasSize(10);

		mockMvc.perform(delete(ME + "/totp").with(secondFactor())).andExpect(status().isNoContent());

		as(get(ME)).andExpect(jsonPath("$.enrolled").value(false));
		assertThat(jdbc.queryForObject("SELECT count(*) FROM mfa_recovery_code WHERE user_id = ?", Integer.class, userId)).isZero();
		assertThat(jdbc.queryForObject("SELECT secret_ciphertext FROM identity_credential WHERE user_id = ? "
				+ "AND credential_type = 'MFA_FACTOR'", String.class, userId)).isNull();
		assertThat(jdbc.queryForObject("SELECT mfa_enabled FROM identity_credential WHERE user_id = ? "
				+ "AND credential_type = 'PASSWORD'", Boolean.class, userId)).isFalse();
		as(post(ME + "/totp/enrollment")).andExpect(status().isOk());
	}

	@Test
	void aUserOnlyEverReachesTheirOwnFactor() throws Exception {
		enrollAndConfirm();
		UUID other = UUID.randomUUID();
		jdbc.update("INSERT INTO platform_user (user_id, email, display_name) VALUES (?, ?, 'Other')", other,
				"other-" + other + "@example.com");
		try {
			mockMvc.perform(get(ME).with(jwt().jwt(j -> j.subject(other.toString()).claim("user_id", other.toString()))))
					.andExpect(jsonPath("$.enrolled").value(false));
		}
		finally {
			jdbc.update("DELETE FROM platform_user WHERE user_id = ?", other);
		}
	}

	// ---- helpers ----

	private byte[] enrollAndConfirm() throws Exception {
		as(post(ME + "/totp/enrollment")).andExpect(status().isOk());
		byte[] secret = secret();
		String code = TotpGenerator.code(secret, TotpGenerator.stepAt(Instant.now()));
		confirm(code).andExpect(status().isOk()).andExpect(jsonPath("$.codes.length()").value(10));
		return secret;
	}

	private List<String> regenerateWithSecondFactor() throws Exception {
		String body = mockMvc.perform(post(ME + "/recovery-codes").with(secondFactor())).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return java.util.Arrays.stream(body.split("\"codes\":\\[")[1].split("]")[0].split(","))
				.map(c -> c.replace("\"", "")).toList();
	}

	private byte[] secret() {
		var row = jdbc.queryForMap("SELECT credential_id, secret_ciphertext FROM identity_credential WHERE user_id = ? "
				+ "AND credential_type = 'MFA_FACTOR'", userId);
		return cipher.open((UUID) row.get("credential_id"), userId, (String) row.get("secret_ciphertext"));
	}

	private String factorStatus(UUID user) {
		return jdbc.queryForObject("SELECT status FROM identity_credential WHERE user_id = ? AND credential_type = 'MFA_FACTOR'",
				String.class, user);
	}

	private ResultActions confirm(String code) throws Exception {
		return as(post(ME + "/totp/enrollment/confirm").contentType(MediaType.APPLICATION_JSON)
				.content("{\"code\":\"" + code + "\"}"));
	}

	private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
		return mockMvc.perform(request.header("Authorization", "Bearer " + token));
	}

	/** A token issued after a second factor (what M-02 issues). */
	private RequestPostProcessor secondFactor() {
		return jwt().jwt(j -> j.subject(userId.toString()).claim("user_id", userId.toString())
				.claim("auth_strength", "mfa_pwd").claim("mfa_at", Instant.now().getEpochSecond()));
	}

	private String login(String email) throws Exception {
		String body = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"%s\", \"password\": \"Abc12345!\"}".formatted(email))).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return body.split("\"accessToken\":\"")[1].split("\"")[0];
	}
}
