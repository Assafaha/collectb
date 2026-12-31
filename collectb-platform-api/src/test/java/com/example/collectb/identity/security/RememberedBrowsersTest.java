package com.example.collectb.identity.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.http.Cookie;

class RememberedBrowsersTest {

	/** Without a database every access fails. */
	private final RememberedBrowsers broken = new RememberedBrowsers(null, null);

	@Test
	void aFailureNeitherStopsASignInNorCountsTheBrowserApart() {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setCookies(new Cookie(RememberedBrowsers.COOKIE, "A".repeat(43)));
		MockHttpServletResponse response = new MockHttpServletResponse();

		broken.remember(request, response, UUID.randomUUID());

		assertThat(response.getHeaderNames()).isEmpty();
		assertThat(broken.find(request, "a@example.com")).isNull();
	}
}
