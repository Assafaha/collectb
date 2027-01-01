package com.example.collectb.identity.config;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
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
 *   <li>{@code collectb-web}: the Angular admin/brand portal</li>
 *   <li>{@code collectb-collector}: the Next.js collector portal</li>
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
 * <p>
 * A sign-in may only return to the origins in {@code collectb.oauth2.clients.*-origins} (SEC-13). Only the development
 * profile names addresses of this computer: Spring accepts any port there, so in production a program on a signed-in
 * person's computer could obtain their access token.
 */
@Configuration
public class Oauth2ClientSeeder {

	static final String ADMIN_CLIENT_ID = "collectb-web";
	static final String COLLECTOR_CLIENT_ID = "collectb-collector";

	/** Runs before the web server takes its first request, so a stored client that is refused is never served. */
	@Bean
	public SmartInitializingSingleton seedOauth2Client(RegisteredClientRepository registeredClientRepository,
			@Value("${collectb.oauth2.clients.admin-origins:}") List<String> adminOrigins,
			@Value("${collectb.oauth2.clients.collector-origins:}") List<String> collectorOrigins) {
		return () -> {
			seed(registeredClientRepository, client(ADMIN_CLIENT_ID, adminOrigins));
			seed(registeredClientRepository, client(COLLECTOR_CLIENT_ID, collectorOrigins));
		};
	}

	/**
	 * A stored client is never changed. Where the configured addresses are https (every deployment), one that was stored
	 * with other addresses stops the start: it could still hold an address of this computer.
	 */
	private static void seed(RegisteredClientRepository repository, RegisteredClient client) {
		RegisteredClient stored = repository.findByClientId(client.getClientId());
		if (stored == null) {
			repository.save(client);
			return;
		}
		boolean deployed = client.getRedirectUris().stream().allMatch(uri -> uri.startsWith("https://"));
		if (deployed && !(stored.getRedirectUris().equals(client.getRedirectUris())
				&& stored.getPostLogoutRedirectUris().equals(client.getPostLogoutRedirectUris()))) {
			throw new IllegalStateException("The stored OAuth client " + client.getClientId()
					+ " has other addresses than collectb.oauth2.clients. In oauth2_registered_client set redirect_uris to "
					+ String.join(",", client.getRedirectUris()) + " and post_logout_redirect_uris to "
					+ String.join(",", client.getPostLogoutRedirectUris()));
		}
	}

	/** Each portal builds its redirect address from the origin the browser shows, and the match is exact. */
	private static RegisteredClient client(String clientId, List<String> configuredOrigins) {
		if (configuredOrigins.isEmpty()) {
			throw new IllegalStateException("collectb.oauth2.clients names no origin for " + clientId);
		}
		Set<String> origins = configuredOrigins.stream()
				.map(origin -> origin.trim().toLowerCase(Locale.ROOT).replaceFirst("/$", ""))
				.collect(Collectors.toCollection(LinkedHashSet::new));
		return baseClient(clientId)
				.redirectUris(uris -> origins.forEach(origin -> uris.add(origin + "/callback")))
				.postLogoutRedirectUris(uris -> origins.forEach(origin -> uris.add(origin + "/")))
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
