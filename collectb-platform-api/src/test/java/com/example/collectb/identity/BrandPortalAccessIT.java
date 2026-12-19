package com.example.collectb.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.example.collectb.PostgresTestcontainerConfiguration;

/** SEC-01: a collector's sign-in session does not carry them into the brand portal. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class BrandPortalAccessIT {

	private static final String PASSWORD = "Abc12345!";
	private static final String WEB_REDIRECT = "http://127.0.0.1:3000/callback";
	private static final String COLLECTOR_REDIRECT = "http://127.0.0.1:3001/callback";
	private static final String VERIFIER = "v".repeat(64);

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbc;

	private String email;
	private MockHttpSession session;

	@BeforeEach
	void aSignedInCollector() throws Exception {
		email = "sec01-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"%s\", \"displayName\": \"C\", \"password\": \"%s\"}".formatted(email, PASSWORD)))
				.andExpect(status().isCreated());
		session = new MockHttpSession();
		mockMvc.perform(post("/login").session(session).with(SecurityMockMvcRequestPostProcessors.csrf())
						.param("username", email).param("password", PASSWORD))
				.andExpect(status().is3xxRedirection());
	}

	@Test
	void theCollectorPortalStillGetsACodeButTheBrandPortalDoesNot() throws Exception {
		assertThat(redirectOf(authorize("collectb-collector", COLLECTOR_REDIRECT, ""))).startsWith(COLLECTOR_REDIRECT);
		assertThat(redirectOf(authorize("collectb-web", WEB_REDIRECT, ""))).isEqualTo("/login?notAllowed");
		assertThat(authorize("collectb-web", WEB_REDIRECT, "&prompt=none").getResponse().getStatus()).isEqualTo(400);
		// an encoded path reaches the same endpoint, so it must meet the same check
		assertThat(redirectOf(mockMvc.perform(get(URI.create("/oauth2/%61uthorize?client_id=collectb-web&response_type=code"
				+ "&scope=collectb.read&redirect_uri=" + WEB_REDIRECT + "&code_challenge=" + "c".repeat(43)
				+ "&code_challenge_method=S256&state=s")).session(session)).andReturn())).isEqualTo("/login?notAllowed");
		mockMvc.perform(get("/login?notAllowed").session(session)).andExpect(status().isOk());
	}

	@Test
	void aBrandRoleOpensItAndLosingTheRoleBeforeTheExchangeClosesIt() throws Exception {
		grantBrandViewer();
		String location = redirectOf(authorize("collectb-web", WEB_REDIRECT, ""));
		assertThat(location).startsWith(WEB_REDIRECT);
		String code = URI.create(location).getQuery().replaceAll(".*code=([^&]+).*", "$1");

		jdbc.update("DELETE FROM role_assignment WHERE scope_type = 'BRAND' "
				+ "AND user_id = (SELECT user_id FROM platform_user WHERE email = ?)", email);

		mockMvc.perform(post("/oauth2/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
						.param("grant_type", "authorization_code").param("client_id", "collectb-web").param("code", code)
						.param("redirect_uri", WEB_REDIRECT).param("code_verifier", VERIFIER))
				.andExpect(status().isBadRequest());
		assertThat(redirectOf(authorize("collectb-web", WEB_REDIRECT, ""))).isEqualTo("/login?notAllowed");
	}

	private void grantBrandViewer() {
		jdbc.update("INSERT INTO role_assignment (role_assignment_id, user_id, role_id, scope_type, scope_id, status, "
				+ "assigned_at, assigned_by) SELECT gen_random_uuid(), u.user_id, r.role_id, 'BRAND', gen_random_uuid(), "
				+ "'ACTIVE', now(), u.user_id FROM platform_user u, role r "
				+ "WHERE u.email = ? AND r.role_name = 'BRAND_VIEWER'", email);
	}

	private MvcResult authorize(String clientId, String redirectUri, String extra) throws Exception {
		String challenge = Base64.getUrlEncoder().withoutPadding()
				.encodeToString(MessageDigest.getInstance("SHA-256").digest(VERIFIER.getBytes()));
		return mockMvc.perform(get("/oauth2/authorize?response_type=code&client_id=" + clientId
				+ "&scope=collectb.read&redirect_uri=" + redirectUri + "&code_challenge=" + challenge
				+ "&code_challenge_method=S256&state=s" + extra).session(session)).andReturn();
	}

	private static String redirectOf(MvcResult result) {
		return result.getResponse().getRedirectedUrl();
	}
}
