package com.example.collectb.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** The application's real settings on a small server: production needs too much else to start here (SEC-09). */
class SessionCookieTest {

	@ParameterizedTest
	@CsvSource({ "production, true", "staging, true", "development, false" }) // development runs on plain http
	void theSessionCookieIsSecureExceptInDevelopment(String profile, boolean secure) throws Exception {
		try (ConfigurableApplicationContext context = new SpringApplicationBuilder(Small.class)
				.run("--server.port=0",
				"--spring.profiles.active=" + profile); HttpClient client = HttpClient.newHttpClient()) {
			URI uri = URI.create("http://127.0.0.1:" + context.getEnvironment().getProperty("local.server.port") + "/");
			String cookie = client.send(HttpRequest.newBuilder(uri).build(), BodyHandlers.discarding()).headers()
					.firstValue("Set-Cookie").orElseThrow();
			assertThat(cookie).startsWith("JSESSIONID=").contains("HttpOnly");
			assertThat(cookie.contains("; Secure")).isEqualTo(secure);
		}
	}

	@Configuration(proxyBeanMethods = false)
	@ImportAutoConfiguration(TomcatServletWebServerAutoConfiguration.class)
	static class Small {

		@Bean
		ServletRegistrationBean<HttpServlet> session() {
			return new ServletRegistrationBean<>(new HttpServlet() {
				@Override
				protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
					request.getSession();
				}
			}, "/");
		}
	}
}
