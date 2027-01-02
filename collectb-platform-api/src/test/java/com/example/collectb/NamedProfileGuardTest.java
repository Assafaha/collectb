package com.example.collectb;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

/** Nobody runs the API as development by forgetting to name a profile (SEC-15). */
class NamedProfileGuardTest {

	/** The real application, which stops before it needs a database. A default profile does not count as a named one. */
	@Test
	void theApplicationDoesNotStartWithoutAProfile() {
		for (String defaults : new String[] { "default", "development" }) {
			assertThatThrownBy(() -> SpringApplication.run(CollectbApplication.class, "--spring.profiles.active=",
					"--spring.profiles.default=" + defaults)).as(defaults).isInstanceOf(IllegalStateException.class)
					.hasMessageContaining("SPRING_PROFILES_ACTIVE");
		}
	}

	@Test
	void anyNamedProfileIsAccepted() {
		for (String profile : new String[] { "development", "production", "staging", "Staging" }) {
			assertThatCode(() -> check(profile)).doesNotThrowAnyException();
		}
	}

	/** Checks that compare the name exactly would take "Production" for something else. */
	@Test
	void aKnownProfileIsWrittenInLowerCase() {
		for (String profile : new String[] { "Production", "PROD", "Development", "Test", "production " }) {
			assertThatThrownBy(() -> check("development", profile)).as(profile).isInstanceOf(IllegalStateException.class)
					.hasMessageContaining("must be written as");
		}
	}

	private static void check(String... profiles) {
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles(profiles);
		NamedProfileGuard guard = new NamedProfileGuard();
		guard.setEnvironment(environment);
		guard.postProcessBeanFactory(null);
	}
}
