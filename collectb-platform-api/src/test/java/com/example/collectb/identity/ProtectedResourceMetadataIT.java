package com.example.collectb.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.jayway.jsonpath.JsonPath;

/** What the API says about itself to OAuth clients names the configured address, not that of the request (SEC-12). */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
		properties = "collectb.oauth2.issuer-uri=https://api.collectb.example")
@Import(PostgresTestcontainerConfiguration.class)
class ProtectedResourceMetadataIT {

	private static final String METADATA = "/.well-known/oauth-protected-resource";

	@Value("${local.server.port}")
	private int port;

	private HttpResponse<String> get(String path, String... headers) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
		if (headers.length > 0) {
			request.headers(headers);
		}
		try (HttpClient client = HttpClient.newHttpClient()) {
			return client.send(request.build(), BodyHandlers.ofString());
		}
	}

	@Test
	void theMetadataNamesTheConfiguredAddress() throws Exception {
		HttpResponse<String> metadata = get(METADATA);
		assertThat(metadata.statusCode()).isEqualTo(200);
		assertThat(JsonPath.<String>read(metadata.body(), "$.resource")).isEqualTo("https://api.collectb.example");
		assertThat(metadata.body()).doesNotContain("127.0.0.1");
	}

	@Test
	void a401PointsToItAtTheConfiguredAddress() throws Exception {
		HttpResponse<String> badToken = get("/api/v1/users/me", "Authorization", "Bearer not-a-token");
		HttpResponse<String> noToken = get("/api/v1/users/me", "X-Requested-With", "XMLHttpRequest");
		// answered by the authorization server's own chain
		HttpResponse<String> userInfo = get("/userinfo", "Authorization", "Bearer not-a-token");
		for (HttpResponse<String> refused : List.of(badToken, noToken, userInfo)) {
			assertThat(refused.statusCode()).isEqualTo(401);
			assertThat(refused.headers().allValues("WWW-Authenticate")).singleElement().asString()
					.contains("resource_metadata=\"https://api.collectb.example" + METADATA + "\"")
					.doesNotContain("127.0.0.1");
		}
	}

	@Test
	void aBrowserIsStillSentToTheLoginPage() throws Exception {
		HttpResponse<String> page = get("/api/v1/users/me", "Accept", "text/html");
		assertThat(page.statusCode()).isEqualTo(302);
		assertThat(page.headers().firstValue("Location")).get().asString().endsWith("/login");
	}
}
