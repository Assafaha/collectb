package com.example.collectb.identity.config;

import java.time.Duration;
import java.util.UUID;

import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;

/**
 * Seeds the first-party PKCE public clients into {@code oauth2_registered_client} on startup, each
 * only if it does not already exist:
 * <ul>
 *   <li>{@code collectb-web}: the Angular admin/brand portal (port 3000)</li>
 *   <li>{@code collectb-collector}: the Next.js collector portal (port 3001)</li>
 * </ul>
 * <p>
 * Registered programmatically (rather than as a raw INSERT in insert.sql) because
 * {@code client_settings}/{@code token_settings} are Spring-internal JSON documents whose exact
 * shape is an implementation detail of {@link JdbcRegisteredClientRepository} - letting
 * {@link RegisteredClientRepository#save} produce them avoids hand-maintaining that format.
 * <p>
 * Per the earlier "Authorization Code + PKCE with hosted login form" decision: no client
 * secret, PKCE required, authorization_code + refresh_token grants only. The collector portal is a
 * separate client (D-12) so it has its own redirect URIs and can be themed on its own, while both
 * portals share the one login at this authorization server.
 */
@Configuration
public class Oauth2ClientSeeder {

	static final String ADMIN_CLIENT_ID = "collectb-web";
	static final String COLLECTOR_CLIENT_ID = "collectb-collector";

	@Bean
	public CommandLineRunner seedOauth2Client(RegisteredClientRepository registeredClientRepository) {
		return args -> {
			seedIfAbsent(registeredClientRepository, adminClient());
			seedIfAbsent(registeredClientRepository, collectorClient());
		};
	}

	private static void seedIfAbsent(RegisteredClientRepository repository, RegisteredClient client) {
		if (repository.findByClientId(client.getClientId()) == null) {
			repository.save(client);
		}
	}

	private static RegisteredClient adminClient() {
		return baseClient(ADMIN_CLIENT_ID)
				.redirectUri("http://127.0.0.1:8080/login/oauth2/code/collectb-web")
				.redirectUri("http://127.0.0.1:3000/callback")
				// The Angular app's redirect_uri is built from window.location.origin, which
				// is "http://localhost:3000" when the browser is pointed at localhost rather
				// than 127.0.0.1 - both hostnames resolve to the same dev server, but OAuth2
				// redirect_uri matching is an exact string comparison, so both variants must
				// be registered or authorization requests from one of the two hostnames fail
				// with "invalid_request: redirect_uri" before the user ever reaches /login.
				.redirectUri("http://localhost:3000/callback")
				.postLogoutRedirectUri("http://127.0.0.1:3000/")
				.postLogoutRedirectUri("http://localhost:3000/")
				.build();
	}

	/** The collector portal's dev origins (port 3001); production origins are added when it is deployed. */
	private static RegisteredClient collectorClient() {
		return baseClient(COLLECTOR_CLIENT_ID)
				.redirectUri("http://127.0.0.1:3001/callback")
				.redirectUri("http://localhost:3001/callback")
				.postLogoutRedirectUri("http://127.0.0.1:3001/")
				.postLogoutRedirectUri("http://localhost:3001/")
				.build();
	}

	private static RegisteredClient.Builder baseClient(String clientId) {
		return RegisteredClient.withId(UUID.randomUUID().toString())
				.clientId(clientId)
				.clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
				.authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
				.authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
				.scope(OidcScopes.OPENID)
				.scope(OidcScopes.PROFILE)
				.scope("collectb.read")
				.scope("collectb.write")
				.clientSettings(ClientSettings.builder()
						.requireAuthorizationConsent(false)
						.requireProofKey(true)
						.build())
				.tokenSettings(TokenSettings.builder()
						.accessTokenTimeToLive(Duration.ofMinutes(15))
						.refreshTokenTimeToLive(Duration.ofDays(30))
						.reuseRefreshTokens(false)
						.build());
	}
}
