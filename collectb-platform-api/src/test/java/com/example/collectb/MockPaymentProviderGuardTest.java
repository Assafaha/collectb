package com.example.collectb;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class MockPaymentProviderGuardTest {

	private static void check(String profile, String provider) {
		check(profile, "collectb.commerce.payment.provider", provider);
	}

	private static void check(String profile, String property, String provider) {
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles(profile);
		if (provider != null) {
			environment.setProperty(property, provider);
		}
		MockPaymentProviderGuard guard = new MockPaymentProviderGuard();
		guard.setEnvironment(environment);
		guard.postProcessBeanFactory(null);
	}

	@Test
	void productionRefusesTheMockProvider() {
		for (String profile : new String[] { "prod", "production" }) {
			assertThatThrownBy(() -> check(profile, "mock")).isInstanceOf(IllegalStateException.class);
			assertThatThrownBy(() -> check(profile, " MOCK ")).isInstanceOf(IllegalStateException.class);
			assertThatCode(() -> check(profile, null)).doesNotThrowAnyException();
		}
		assertThatThrownBy(() -> check("production", "collectb.market.enabled", "true"))
				.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> check("staging", "collectb.market.enabled", " TRUE "))
				.isInstanceOf(IllegalStateException.class);
		assertThatCode(() -> check("development", "collectb.market.enabled", "true")).doesNotThrowAnyException();
		assertThatThrownBy(() -> check("staging", "mock")).isInstanceOf(IllegalStateException.class);
		assertThatCode(() -> check("development", "mock")).doesNotThrowAnyException();
	}
}
