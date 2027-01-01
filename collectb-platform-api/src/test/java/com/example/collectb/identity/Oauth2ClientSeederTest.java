package com.example.collectb.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;

import com.example.collectb.identity.config.Oauth2ClientSeeder;

/** A sign-in returns only to the portals' configured origins (SEC-13). */
class Oauth2ClientSeederTest {

	private static final List<String> ADMIN = List.of("https://brands.collectb.com");
	private static final List<String> COLLECTOR = List.of("https://Collectb.com/", "https://www.collectb.com");
	private static final List<String> LOCAL = List.of("http://127.0.0.1:3001", "http://localhost:3001");

	private final Map<String, RegisteredClient> stored = new HashMap<>();
	private final RegisteredClientRepository repository = mock(RegisteredClientRepository.class);

	@BeforeEach
	void repositoryKeepsWhatIsSaved() {
		when(repository.findByClientId(any())).thenAnswer(call -> stored.get(call.<String>getArgument(0)));
		doAnswer(call -> {
			RegisteredClient client = call.getArgument(0);
			return stored.put(client.getClientId(), client);
		}).when(repository).save(any());
	}

	private void start(List<String> admin, List<String> collector) {
		new Oauth2ClientSeeder().seedOauth2Client(repository, admin, collector).afterSingletonsInstantiated();
	}

	@Test
	void onlyTheConfiguredOriginsAreRegistered() {
		start(ADMIN, COLLECTOR);

		RegisteredClient admin = stored.get("collectb-web");
		assertThat(admin.getRedirectUris()).isEqualTo(Set.of("https://brands.collectb.com/callback"));
		assertThat(admin.getPostLogoutRedirectUris()).isEqualTo(Set.of("https://brands.collectb.com/"));
		RegisteredClient collector = stored.get("collectb-collector");
		assertThat(collector.getRedirectUris())
				.isEqualTo(Set.of("https://collectb.com/callback", "https://www.collectb.com/callback"));
		assertThat(collector.getPostLogoutRedirectUris())
				.isEqualTo(Set.of("https://collectb.com/", "https://www.collectb.com/"));

		start(ADMIN, COLLECTOR);
		assertThat(stored.get("collectb-web")).isSameAs(admin);
	}

	@Test
	void aDeploymentRefusesAStoredClientWithOtherAddresses() {
		start(LOCAL, LOCAL);
		assertThatThrownBy(() -> start(ADMIN, COLLECTOR)).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("collectb-web").hasMessageContaining("https://brands.collectb.com/callback");

		stored.clear();
		start(ADMIN, COLLECTOR);
		stored.computeIfPresent("collectb-collector", (id, client) -> RegisteredClient.from(client)
				.redirectUri("http://127.0.0.1:3001/callback").build());
		assertThatThrownBy(() -> start(ADMIN, COLLECTOR)).hasMessageContaining("collectb-collector");

		stored.clear();
		start(ADMIN, COLLECTOR);
		stored.computeIfPresent("collectb-web", (id, client) -> RegisteredClient.from(client)
				.postLogoutRedirectUri("http://127.0.0.1:3000/").build());
		assertThatThrownBy(() -> start(ADMIN, COLLECTOR)).hasMessageContaining("collectb-web");
	}

	@Test
	void aClientIsNotRegisteredWithoutAnOrigin() {
		assertThatThrownBy(() -> start(List.of(), COLLECTOR)).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("collectb-web");
		assertThat(stored).isEmpty();
	}
}
