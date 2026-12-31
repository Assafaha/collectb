package com.example.collectb.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import com.example.collectb.identity.web.AuthController;

class LimitedAuthenticationProviderTest {

	private final List<Object> events = new ArrayList<>();
	private RuntimeException broken = new InternalAuthenticationServiceException("typed@example.com");
	private final LimitedAuthenticationProvider provider = new LimitedAuthenticationProvider(new AuthenticationProvider() {
		@Override
		public Authentication authenticate(Authentication authentication) {
			if (broken != null) {
				throw broken;
			}
			return authentication;
		}

		@Override
		public boolean supports(Class<?> authentication) {
			return true;
		}
	}, new SignInLimit(), new RememberedBrowsers(null, null), events::add);

	@Test
	void anOutageStaysAnOutageAndPausesNobody() {
		Authentication attempt = UsernamePasswordAuthenticationToken.unauthenticated("a@example.com", "right");
		for (int i = 0; i < SignInLimit.TRIES * 2; i++) {
			assertThatThrownBy(() -> provider.authenticate(attempt)).isSameAs(broken);
		}
		broken = null;
		assertThat(provider.authenticate(attempt)).isSameAs(attempt);
		assertThat(events).isEmpty();
	}

	@Test
	void theLoginApiDoesNotCallAnOutageAWrongPassword() {
		ResponseEntity<String> answer = new AuthController(null, null, null, null, null)
				.handleOutage(new InternalAuthenticationServiceException("typed@example.com"));
		assertThat(answer.getStatusCode().value()).isEqualTo(503);
		assertThat(answer.getBody()).doesNotContain("typed");
	}
}
