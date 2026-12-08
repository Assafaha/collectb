package com.example.collectb.identity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.example.collectb.identity.security.SameOriginRedirectStrategy;

class SameOriginRedirectStrategyTest {

	@Test
	void dropsSchemeAndHost_keepingTheEncodedQuery() throws Exception {
		assertThat(redirect("http://localhost:8080/oauth2/authorize?redirect_uri=http%3A%2F%2Fa%2Fcallback&continue"))
				.isEqualTo("/oauth2/authorize?redirect_uri=http%3A%2F%2Fa%2Fcallback&continue");
	}

	@Test
	void neverProducesAProtocolRelativeTarget() throws Exception {
		assertThat(redirect("http://localhost:8080//evil.example/x")).isEqualTo("/evil.example/x");
		assertThat(redirect("http://localhost:8080/\\evil.example")).isEqualTo("/evil.example");
		assertThat(redirect("http://localhost:8080")).isEqualTo("/");
	}

	@Test
	void leavesARelativeTargetAlone() throws Exception {
		assertThat(redirect("/")).isEqualTo("/");
	}

	private static String redirect(String url) throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();
		new SameOriginRedirectStrategy().sendRedirect(new MockHttpServletRequest(), response, url);
		return response.getRedirectedUrl();
	}
}
