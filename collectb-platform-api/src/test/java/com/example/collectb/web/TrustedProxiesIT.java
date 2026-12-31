package com.example.collectb.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.identity.security.SignInLimit;

/** Behind a trusted proxy the sign-in limit and the audit log get the visitor's address (SEC-06). */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "collectb.web.trusted-proxies=127.0.0.1")
@Import(PostgresTestcontainerConfiguration.class)
class TrustedProxiesIT {

	@Value("${local.server.port}")
	private int port;
	@Autowired
	private JdbcTemplate jdbc;
	@MockitoSpyBean
	private SignInLimit limit;

	/** The names an operator would use for environment variables must be caught too. */
	@Test
	void anEnvironmentVariableCannotTurnSpringsOwnSupportOn() {
		for (String name : TrustedProxies.FORBIDDEN) {
			StandardEnvironment environment = new StandardEnvironment();
			environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
					new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
							Map.of(name.toUpperCase().replace('.', '_').replace("-", ""), "x",
									"SERVER_REQUEST_HEADER_FORWARDED_STRATEGY", "none")));
			ConfigurationPropertySources.attach(environment);
			assertThatThrownBy(() -> new TrustedProxies("", environment)).hasMessageContaining(name);
		}
	}

	/** The API does not see HTTPS that ends at a load balancer, so it must not write a scheme into a redirect (SEC-09). */
	@Test
	void aRedirectDoesNotNameTheSchemeOfTheRequest() throws Exception {
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/mfa"))
				.header("Accept", "text/html").header("X-Forwarded-Proto", "https").build();
		try (HttpClient client = HttpClient.newHttpClient()) {
			assertThat(client.send(request, BodyHandlers.ofString()).headers().firstValue("Location")).contains("/login");
		}
	}

	@Test
	void theLimitAndTheAuditLogUseTheVisitorsAddress() throws Exception {
		String email = "visitor-" + UUID.randomUUID() + "@example.com";
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/login"))
				.header("Content-Type", "application/json").header("X-Forwarded-For", "203.0.113.1, 198.51.100.77")
				.POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"" + email + "\",\"password\":\"wrong\"}")).build();
		try (HttpClient client = HttpClient.newHttpClient()) {
			assertThat(client.send(request, BodyHandlers.ofString()).statusCode()).isEqualTo(401);
		}

		verify(limit).attempt(email, "198.51.100.77");
		assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM audit_event WHERE action = 'LOGIN_FAILED' AND source_ip = '198.51.100.77'
				""", Integer.class)).isEqualTo(1);
	}
}
