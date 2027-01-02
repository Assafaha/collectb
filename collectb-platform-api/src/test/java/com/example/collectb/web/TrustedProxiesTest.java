package com.example.collectb.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServer;
import org.springframework.mock.env.MockEnvironment;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Over a real connection, which comes from 127.0.0.1: the header is handled by the server, not by Spring. */
@ExtendWith(OutputCaptureExtension.class)
class TrustedProxiesTest {

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			// nobody is trusted, or somebody else is
			"''                    | 198.51.100.7                         | 127.0.0.1",
			"10.0.0.0/8            | 198.51.100.7                         | 127.0.0.1",
			// the proxy is trusted: the visitor's address, never what the visitor wrote in front of it
			"127.0.0.1             | 198.51.100.7                         | 198.51.100.7",
			"127.0.0.1             | 203.0.113.1, 127.0.0.1, 198.51.100.7 | 198.51.100.7",
			"127.0.0.0/8           | 2001:db8::7                          | 2001:db8::7",
			// a second proxy counts only if it is named too
			"127.0.0.1, 10.1.2.3   | 203.0.113.1, 198.51.100.7, 10.1.2.3  | 198.51.100.7",
			"127.0.0.1             | 198.51.100.7, 10.1.2.3               | 10.1.2.3",
			// the proxy sent no header
			"127.0.0.1             | ''                                   | 127.0.0.1" })
	void onlyATrustedProxyIsBelieved(String trusted, String header, String seen) throws Exception {
		assertThat(seenBy(trusted, header)).isEqualTo(seen + " http");
	}

	@ParameterizedTest
	@ValueSource(strings = { "198.51.100.7:4711", "[2001:db8::7]:4711", "[2001:db8::7]", "unknown" })
	void whatIsNotAPlainAddressLeavesOneWarning(String header, CapturedOutput output) throws Exception {
		assertThat(seenBy("127.0.0.1", header, 2)).isEqualTo(header + " http"); // not cut off silently
		assertThat(output.getOut().split("something else than a plain address", -1)).hasSize(2);
		assertThat(output).doesNotContain(header);
	}

	@ParameterizedTest
	@ValueSource(strings = { "198.51.100.7", "2001:db8::7", "" })
	void aPlainAddressLeavesNoWarning(String header, CapturedOutput output) throws Exception {
		seenBy("127.0.0.1", header);
		assertThat(output).doesNotContain("something else than a plain address");
	}

	@ParameterizedTest
	@ValueSource(strings = { "proxy.internal", "0.0.0.0/0", "0.0.0.0/00", "::/0", "::/000", "10.0.0.0/33", "10.0.0", "10.0.0.1,", "10\\..*", "*",
			"999.1.1.1" })
	void whatIsNotClearlyAnAddressStopsTheStart(String trusted) {
		assertThatThrownBy(() -> new TrustedProxies(trusted, environment()))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining(TrustedProxies.PROPERTY);
	}

	@Test
	void springsOwnSupportMustStayOff() {
		refused(new MockEnvironment(), TrustedProxies.STRATEGY); // left out, it may turn itself on
		refused(environment().withProperty(TrustedProxies.STRATEGY, "web_server"), TrustedProxies.STRATEGY);
		for (String forbidden : TrustedProxies.FORBIDDEN) {
			refused(environment().withProperty(forbidden, "X-Forwarded-For"), forbidden);
		}
	}

	private static void refused(MockEnvironment environment, String named) {
		assertThatThrownBy(() -> new TrustedProxies("", environment)).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining(named);
	}

	private static MockEnvironment environment() {
		return new MockEnvironment().withProperty(TrustedProxies.STRATEGY, "none");
	}

	private static String seenBy(String trusted, String header) throws Exception {
		return seenBy(trusted, header, 1);
	}

	private static String seenBy(String trusted, String header, int times) throws Exception {
		TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory(0);
		new TrustedProxies(trusted, environment()).customize(factory);
		WebServer server = factory.getWebServer(context -> context.addServlet("seen", new Seen()).addMapping("/"));
		server.start();
		try (HttpClient client = HttpClient.newHttpClient()) {
			HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getPort() + "/"))
					.header("X-Forwarded-Proto", "https");
			if (!header.isEmpty()) {
				request.header("X-Forwarded-For", header);
			}
			for (int i = 1; i < times; i++) {
				client.send(request.build(), BodyHandlers.ofString());
			}
			return client.send(request.build(), BodyHandlers.ofString()).body();
		}
		finally {
			server.stop();
		}
	}

	private static class Seen extends HttpServlet {
		@Override
		protected void doGet(HttpServletRequest request, HttpServletResponse response) throws java.io.IOException {
			response.getWriter().print(request.getRemoteAddr() + " " + request.getScheme());
		}
	}
}
