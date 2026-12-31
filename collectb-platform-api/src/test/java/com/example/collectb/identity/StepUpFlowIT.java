package com.example.collectb.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.identity.service.MfaFactorService;
import com.example.collectb.identity.service.MfaSecretCipher;
import com.example.collectb.identity.service.TotpGenerator;
import com.jayway.jsonpath.JsonPath;

/** M-02: an authorization request with acr_values=mfa goes through the second-factor page and ends in an mfa token. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class StepUpFlowIT {

	private static final String CLIENT_ID = "collectb-web";
	private static final String REDIRECT_URI = "http://127.0.0.1:3000/callback";
	private static final String PASSWORD = "Abc12345!";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private JwtDecoder jwtDecoder;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private MfaFactorService mfa;
	@Autowired
	private MfaSecretCipher cipher;

	@Autowired
	private org.springframework.security.authentication.AuthenticationEventPublisher events;

	private String email;
	private UUID userId;
	private byte[] secret;

	@BeforeEach
	void enrolledUser() throws Exception {
		email = "stepup-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"%s\", \"displayName\": \"Step Up\", \"password\": \"%s\"}".formatted(email, PASSWORD)))
				.andExpect(status().isCreated());
		userId = jdbc.queryForObject("SELECT user_id FROM platform_user WHERE email = ?", UUID.class, email);
		// the brand portal admits brand and platform accounts only (SEC-01)
		jdbc.update("INSERT INTO role_assignment (role_assignment_id, user_id, role_id, scope_type, scope_id, status, "
				+ "assigned_at, assigned_by) SELECT gen_random_uuid(), ?, role_id, 'BRAND', gen_random_uuid(), 'ACTIVE', "
				+ "now(), ? FROM role WHERE role_name = 'BRAND_VIEWER'", userId, userId);
		String enrollment = mfa.beginEnrollment(userId).secretBase32();
		secret = base32Decode(enrollment);
		mfa.confirmEnrollment(userId, TotpGenerator.code(secret, TotpGenerator.stepAt(Instant.now())));
	}

	@Test
	void withoutAcrTheTokenIsPasswordStrength() throws Exception {
		Jwt jwt = signInAndGetToken(null, false);

		assertThat(jwt.getClaimAsString("auth_strength")).isEqualTo("pwd");
		assertThat(jwt.getClaimAsStringList("amr")).containsExactly("pwd");
		assertThat(jwt.getClaims()).doesNotContainKey("mfa_at");
	}

	@Test
	void acrMfaSendsTheUserThroughTheSecondFactorAndIssuesAnMfaToken() throws Exception {
		Instant before = Instant.now().minusSeconds(2);
		Jwt jwt = signInAndGetToken("mfa", true);

		assertThat(jwt.getClaimAsString("auth_strength")).isEqualTo("mfa_pwd");
		assertThat(jwt.getClaimAsStringList("amr")).containsExactly("pwd", "otp");
		assertThat(jwt.getClaimAsString("acr")).isEqualTo("mfa");
		long mfaAt = ((Number) jwt.getClaims().get("mfa_at")).longValue();
		assertThat(mfaAt).isBetween(before.getEpochSecond(), Instant.now().getEpochSecond() + 1);
		assertThat(jwt.getExpiresAt()).isBeforeOrEqualTo(Instant.ofEpochSecond(mfaAt).plusSeconds(600).plusSeconds(1));
		assertThat(jwt.getClaimAsStringList("permissions")).noneMatch(p -> p.contains("FACTOR"));
	}

	@Test
	void issuingAndRevokingASteppedUpTokenIsAudited() throws Exception {
		Jwt jwt = signInAndGetToken("mfa", true);

		// published as the endpoint does: it is closed to public clients, and both portals are public
		events.publishAuthenticationSuccess(
				new org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenRevocationAuthenticationToken(
						jwt.getTokenValue(), new org.springframework.security.authentication.TestingAuthenticationToken(
								CLIENT_ID, null), null));

		assertThat(jdbc.queryForList("SELECT action || ' ' || coalesce(state_after ->> 'authStrength', '') "
				+ "FROM audit_event WHERE actor_id = ? AND action LIKE 'TOKEN%' ORDER BY occurred_at", String.class,
				userId.toString())).endsWith("TOKEN_ISSUED [\"mfa_pwd\"]", "TOKEN_REVOKED ");
	}

	@Test
	void aWrongCodeStaysOnThePageAndIssuesNothing() throws Exception {
		MockHttpSession session = new MockHttpSession();
		String uri = authorizeUri("mfa", "s", challenge("v".repeat(43)));
		login(session, uri);
		mockMvc.perform(get(uri).session(session)).andExpect(status().is3xxRedirection());

		MvcResult wrong = mockMvc.perform(post("/mfa").session(session).with(SecurityMockMvcRequestPostProcessors.csrf())
				.param("code", "000000")).andExpect(status().isOk()).andReturn();

		assertThat(wrong.getResponse().getContentAsString()).contains("was not accepted");
		MvcResult again = mockMvc.perform(get(uri).session(session)).andReturn();
		assertThat(again.getResponse().getRedirectedUrl()).endsWith("/mfa");
	}

	@Test
	void aSilentRequestForMfaIsRefusedWithoutRedirectingToTheClient() throws Exception {
		MockHttpSession session = new MockHttpSession();
		String uri = authorizeUri("mfa", "s", challenge("v".repeat(43))) + "&prompt=none";
		login(session, authorizeUri("mfa", "s", challenge("v".repeat(43))));

		MvcResult result = mockMvc.perform(get(uri).session(session)).andReturn();

		assertThat(result.getResponse().getStatus()).isEqualTo(400);
		assertThat(result.getResponse().getRedirectedUrl()).isNull();
	}

	@Test
	void turningTheFactorOffEndsTheWindowAtTheNextRenewal() throws Exception {
		MockHttpSession session = new MockHttpSession();
		String verifier = "v".repeat(43);
		login(session, authorizeUri("mfa", "s", challenge(verifier)));
		mockMvc.perform(get(authorizeUri("mfa", "s", challenge(verifier))).session(session));
		mockMvc.perform(post("/mfa").session(session).with(SecurityMockMvcRequestPostProcessors.csrf())
				.param("code", TotpGenerator.code(secret, TotpGenerator.stepAt(Instant.now()) + 1)))
				.andExpect(status().is3xxRedirection());

		mfa.disable(userId);

		String again = authorizeUri("mfa", "t", challenge(verifier)) + "&prompt=none";
		Jwt renewed = exchange(session, again, verifier);
		assertThat(renewed.getClaimAsString("auth_strength")).isEqualTo("pwd");
		assertThat(renewed.getClaimAsString("acr")).isEqualTo("pwd");
		assertThat(renewed.getClaims()).doesNotContainKey("mfa_at");
	}

	@Test
	void aSilentRenewalKeepsTheOriginalSecondFactorTimeAndNeverRenewsIt() throws Exception {
		MockHttpSession session = new MockHttpSession();
		String verifier = "w".repeat(43);
		String uri = authorizeUri("mfa", "s", challenge(verifier));
		login(session, uri);
		mockMvc.perform(get(uri).session(session)).andExpect(status().is3xxRedirection());
		mockMvc.perform(post("/mfa").session(session).with(SecurityMockMvcRequestPostProcessors.csrf())
				.param("code", TotpGenerator.code(secret, TotpGenerator.stepAt(Instant.now()) + 1)))
				.andExpect(status().is3xxRedirection());
		long original = mfaAtOf(session, uri, verifier);

		// the same session asks again, silently and with acr_values: the time stays the original one
		String again = authorizeUri("mfa", "t", challenge(verifier)) + "&prompt=none";
		assertThat(mfaAtOf(session, again, verifier)).isEqualTo(original);

		// without acr_values the same session gets a password-strength token, even inside the window
		String plain = authorizeUri(null, "u", challenge(verifier)) + "&prompt=none";
		String redirect = mockMvc.perform(get(plain).session(session)).andReturn().getResponse().getRedirectedUrl();
		String body = mockMvc.perform(post("/oauth2/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.param("grant_type", "authorization_code").param("client_id", CLIENT_ID).param("code", param(redirect, "code"))
				.param("redirect_uri", REDIRECT_URI).param("code_verifier", verifier)).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		Jwt jwt = jwtDecoder.decode(JsonPath.<String>read(body, "$.access_token"));
		assertThat(jwt.getClaimAsString("auth_strength")).isEqualTo("pwd");
		assertThat(jwt.getClaims()).doesNotContainKey("mfa_at");
	}

	private long mfaAtOf(MockHttpSession session, String uri, String verifier) throws Exception {
		return ((Number) exchange(session, uri, verifier).getClaims().get("mfa_at")).longValue();
	}

	private Jwt exchange(MockHttpSession session, String uri, String verifier) throws Exception {
		String redirect = mockMvc.perform(get(uri).session(session)).andReturn().getResponse().getRedirectedUrl();
		String body = mockMvc.perform(post("/oauth2/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.param("grant_type", "authorization_code").param("client_id", CLIENT_ID).param("code", param(redirect, "code"))
				.param("redirect_uri", REDIRECT_URI).param("code_verifier", verifier)).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return jwtDecoder.decode(JsonPath.<String>read(body, "$.access_token"));
	}

	// ---- helpers ----

	private Jwt signInAndGetToken(String acr, boolean secondFactor) throws Exception {
		MockHttpSession session = new MockHttpSession();
		String verifier = "u".repeat(43);
		String uri = authorizeUri(acr, "s", challenge(verifier));
		login(session, uri);
		MvcResult authorize = mockMvc.perform(get(uri).session(session)).andExpect(status().is3xxRedirection()).andReturn();
		if (secondFactor) {
			assertThat(authorize.getResponse().getRedirectedUrl()).endsWith("/mfa");
			mockMvc.perform(post("/mfa").session(session).with(SecurityMockMvcRequestPostProcessors.csrf())
					.param("code", TotpGenerator.code(secret, TotpGenerator.stepAt(Instant.now()) + 1)))
					.andExpect(status().is3xxRedirection());
			authorize = mockMvc.perform(get(uri).session(session)).andExpect(status().is3xxRedirection()).andReturn();
		}
		String redirect = authorize.getResponse().getRedirectedUrl();
		assertThat(redirect).startsWith(REDIRECT_URI);
		String body = mockMvc.perform(post("/oauth2/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.param("grant_type", "authorization_code").param("client_id", CLIENT_ID).param("code", param(redirect, "code"))
				.param("redirect_uri", REDIRECT_URI).param("code_verifier", verifier)).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return jwtDecoder.decode(JsonPath.read(body, "$.access_token"));
	}

	private void login(MockHttpSession session, String authorizeUri) throws Exception {
		mockMvc.perform(get(authorizeUri).session(session)).andExpect(status().is3xxRedirection());
		mockMvc.perform(post("/login").session(session).with(SecurityMockMvcRequestPostProcessors.csrf())
				.param("username", email).param("password", PASSWORD)).andExpect(status().is3xxRedirection());
	}

	private static String authorizeUri(String acr, String state, String challenge) {
		return "/oauth2/authorize?response_type=code&client_id=" + CLIENT_ID + "&scope=openid&redirect_uri=" + REDIRECT_URI
				+ "&code_challenge=" + challenge + "&code_challenge_method=S256&state=" + state
				+ (acr == null ? "" : "&acr_values=" + acr);
	}

	private static String challenge(String verifier) throws Exception {
		byte[] hash = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
		return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
	}

	private static String param(String url, String name) {
		Matcher m = Pattern.compile("[?&]" + Pattern.quote(name) + "=([^&]+)").matcher("?" + URI.create(url).getRawQuery());
		if (m.find()) {
			return m.group(1);
		}
		throw new IllegalStateException(name + " not in " + url);
	}

	private static byte[] base32Decode(String text) {
		String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
		java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
		int buffer = 0;
		int bits = 0;
		for (char c : text.toCharArray()) {
			int v = alphabet.indexOf(c);
			if (v < 0) {
				continue;
			}
			buffer = (buffer << 5) | v;
			bits += 5;
			if (bits >= 8) {
				out.write((buffer >> (bits - 8)) & 0xFF);
				bits -= 8;
			}
		}
		return out.toByteArray();
	}
}
