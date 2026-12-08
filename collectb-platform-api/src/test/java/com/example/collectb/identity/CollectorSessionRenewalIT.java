package com.example.collectb.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponentsBuilder;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.jayway.jsonpath.JsonPath;

/**
 * R-09: how a public PKCE client outlives its 15-minute access token. The authorization server gives it no refresh
 * token, so the portal repeats the code flow with {@code prompt=none} on the login session it already has. Because
 * that session can renew for as long as it is used, each token must reflect the account as it is now.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class CollectorSessionRenewalIT {

	private static final String CLIENT_ID = "collectb-collector";
	private static final String REDIRECT_URI = "http://127.0.0.1:3001/callback";
	private static final String VERIFIER = "verifier-0123456789-0123456789-0123456789-0123456789";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private JwtDecoder jwtDecoder;

	private String email;

	private MockHttpSession signIn() throws Exception {
		MockHttpSession session = new MockHttpSession();
		signIn(session);
		return session;
	}

	/** Registers a collector, submits the login form in the session and returns where it redirects. */
	private String signIn(MockHttpSession session) throws Exception {
		email = "renew-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Renew", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated());
		var login = mockMvc.perform(post("/login").session(session).with(SecurityMockMvcRequestPostProcessors.csrf())
				.param("username", email).param("password", "Abc12345!"))
				.andExpect(status().is3xxRedirection())
				.andReturn();
		return login.getResponse().getRedirectedUrl();
	}

	/** Where the answer to an authorize request made with {@code prompt=none} redirects to. */
	private String silentRedirect(MockHttpSession session) throws Exception {
		String challenge = Base64.getUrlEncoder().withoutPadding()
				.encodeToString(MessageDigest.getInstance("SHA-256").digest(VERIFIER.getBytes(StandardCharsets.US_ASCII)));
		var result = mockMvc.perform(get("/oauth2/authorize").session(session)
				.queryParam("response_type", "code").queryParam("client_id", CLIENT_ID)
				.queryParam("scope", "openid collectb.read").queryParam("redirect_uri", REDIRECT_URI)
				.queryParam("code_challenge", challenge).queryParam("code_challenge_method", "S256")
				.queryParam("state", "s1").queryParam("prompt", "none"))
				.andExpect(status().is3xxRedirection())
				.andReturn();
		return result.getResponse().getRedirectedUrl();
	}

	private String silentCode(MockHttpSession session) throws Exception {
		String location = silentRedirect(session);
		assertThat(location).startsWith(REDIRECT_URI);
		return UriComponentsBuilder.fromUriString(location).build().getQueryParams().getFirst("code");
	}

	private ResultActions requestToken(String code) throws Exception {
		return mockMvc.perform(post("/oauth2/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.param("grant_type", "authorization_code").param("client_id", CLIENT_ID)
				.param("code", code).param("redirect_uri", REDIRECT_URI).param("code_verifier", VERIFIER));
	}

	private String exchange(String code) throws Exception {
		return requestToken(code).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
	}

	@Test
	void noRefreshTokenIsIssuedButTheLoginSessionRenewsTheAccessTokenSilently() throws Exception {
		MockHttpSession session = signIn();

		String first = exchange(silentCode(session));
		assertThat(JsonPath.<Map<String, Object>>read(first, "$")).doesNotContainKey("refresh_token");

		String second = exchange(silentCode(session));
		assertThat(JsonPath.<String>read(second, "$.access_token"))
				.isNotEqualTo(JsonPath.<String>read(first, "$.access_token"));
	}

	@Test
	void withoutALoginSessionNoCodeIsIssued() throws Exception {
		assertThat(silentRedirect(new MockHttpSession())).isEqualTo("/login");
	}

	@Test
	void aSilentAttemptDoesNotReplaceTheRequestAnInteractiveSignInReturnsTo() throws Exception {
		MockHttpSession anonymous = new MockHttpSession();
		mockMvc.perform(get("/oauth2/authorize").session(anonymous)
				.queryParam("response_type", "code").queryParam("client_id", CLIENT_ID)
				.queryParam("scope", "openid").queryParam("redirect_uri", REDIRECT_URI)
				.queryParam("code_challenge", "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")
				.queryParam("code_challenge_method", "S256").queryParam("state", "interactive"))
				.andExpect(status().is3xxRedirection());
		silentRedirect(anonymous);

		assertThat(signIn(anonymous)).contains("state=interactive").doesNotContain("prompt=none");
	}

	@Test
	void aSuspendedAccountCannotRenew() throws Exception {
		MockHttpSession session = signIn();
		exchange(silentCode(session));
		jdbc.update("UPDATE platform_user SET account_status = 'SUSPENDED' WHERE email = ?", email);

		requestToken(silentCode(session))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("invalid_grant"));
	}

	@Test
	void aRevokedRoleIsLeftOutOfTheRenewedToken() throws Exception {
		MockHttpSession session = signIn();
		String first = exchange(silentCode(session));
		assertThat(jwtDecoder.decode(JsonPath.read(first, "$.access_token")).getClaimAsStringList("roles"))
				.contains("COLLECTOR");
		jdbc.update("""
				UPDATE role_assignment SET status = 'REVOKED'
				WHERE user_id = (SELECT user_id FROM platform_user WHERE email = ?)
				""", email);

		String renewed = exchange(silentCode(session));

		var token = jwtDecoder.decode(JsonPath.read(renewed, "$.access_token"));
		assertThat(token.getClaimAsStringList("roles")).isEmpty();
		assertThat(token.getClaimAsStringList("permissions")).isEmpty();
	}
}
