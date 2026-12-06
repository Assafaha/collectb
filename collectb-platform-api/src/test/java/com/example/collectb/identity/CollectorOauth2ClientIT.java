package com.example.collectb.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.example.collectb.PostgresTestcontainerConfiguration;

/**
 * The collector portal (Next.js, port 3001) uses its own public PKCE client, separate from the
 * admin/brand portal's {@code collectb-web} (D-12): it must be registered with PKCE required and
 * no secret, accept only its own redirect URIs, and not accept the admin portal's.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class CollectorOauth2ClientIT {

	private static final String COLLECTOR_CLIENT_ID = "collectb-collector";
	private static final String COLLECTOR_REDIRECT_URI = "http://127.0.0.1:3001/callback";
	private static final String ADMIN_REDIRECT_URI = "http://127.0.0.1:3000/callback";
	// Not loopback: Spring ignores the port of http://127.0.0.1 redirects (RFC 8252), so only a real host proves rejection.
	private static final String UNREGISTERED_REDIRECT_URI = "https://evil.example/callback";
	private static final String CODE_CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private RegisteredClientRepository registeredClientRepository;

	@Test
	void collectorClientIsRegisteredAsPublicPkceClient() {
		RegisteredClient client = registeredClientRepository.findByClientId(COLLECTOR_CLIENT_ID);

		assertThat(client).isNotNull();
		assertThat(client.getClientAuthenticationMethods()).containsExactly(ClientAuthenticationMethod.NONE);
		assertThat(client.getAuthorizationGrantTypes())
				.containsExactlyInAnyOrder(AuthorizationGrantType.AUTHORIZATION_CODE, AuthorizationGrantType.REFRESH_TOKEN);
		assertThat(client.getClientSettings().isRequireProofKey()).isTrue();
		assertThat(client.getRedirectUris()).containsExactlyInAnyOrder(
				COLLECTOR_REDIRECT_URI, "http://localhost:3001/callback");
		assertThat(client.getRedirectUris()).doesNotContain(ADMIN_REDIRECT_URI);
	}

	@Test
	void authorizeWithCollectorClientAndItsRedirectUri_sendsAnonymousUserToTheSharedLogin() throws Exception {
		MvcResult result = mockMvc.perform(get(authorizeUri(COLLECTOR_REDIRECT_URI)).session(new MockHttpSession()))
				.andReturn();

		assertThat(result.getResponse().getStatus()).isBetween(300, 399);
		assertThat(result.getResponse().getRedirectedUrl()).contains("/login");
	}

	@Test
	void authorizeWithCollectorClientAndAnUnregisteredRedirectUri_isRejected() throws Exception {
		MvcResult result = mockMvc.perform(get(authorizeUri(UNREGISTERED_REDIRECT_URI)).with(user("someone")))
				.andReturn();

		// For a signed-in user an unregistered redirect_uri is refused, never redirected to.
		String redirected = result.getResponse().getRedirectedUrl();
		assertThat(redirected == null || !redirected.startsWith(UNREGISTERED_REDIRECT_URI)).isTrue();
		assertThat(result.getResponse().getStatus()).isGreaterThanOrEqualTo(400);
	}

	private static String authorizeUri(String redirectUri) {
		return "/oauth2/authorize?response_type=code&client_id=" + COLLECTOR_CLIENT_ID
				+ "&scope=openid&redirect_uri=" + redirectUri
				+ "&code_challenge=" + CODE_CHALLENGE + "&code_challenge_method=S256&state=abc";
	}
}
