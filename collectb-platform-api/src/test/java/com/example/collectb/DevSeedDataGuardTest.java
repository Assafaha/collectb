package com.example.collectb;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** The development seed data must never be enabled in production, and the check must run before any bean exists. */
class DevSeedDataGuardTest {

	private ApplicationContextRunner runner() {
		return new ApplicationContextRunner().withUserConfiguration(DevSeedDataGuard.class);
	}

	@Test
	void productionProfilesRefuseToStartWithTheSeedContext() {
		for (String profile : new String[] {"prod", "production", "development,prod"}) {
			for (String contexts : new String[] {"baseline,dev-seed", "dev-seed", " baseline , DEV-SEED "}) {
				runner().withPropertyValues("spring.profiles.active=" + profile, "spring.liquibase.contexts=" + contexts)
						.run(context -> {
							assertThat(context).as(profile + " / " + contexts).hasFailed();
							assertThat(context.getStartupFailure())
									.hasStackTraceContaining("must not be enabled in the production profile");
						});
			}
		}
	}

	@Test
	void productionProfilesRefuseToStartWithoutExplicitContexts() {
		runner().withPropertyValues("spring.profiles.active=prod").run(context -> {
			assertThat(context).hasFailed();
			assertThat(context.getStartupFailure()).hasStackTraceContaining("spring.liquibase.contexts must be set");
		});
		runner().withPropertyValues("spring.profiles.active=production", "spring.liquibase.contexts= ")
				.run(context -> assertThat(context).hasFailed());
	}

	@Test
	void productionStartsWithTheBaselineContextOnly() {
		runner().withPropertyValues("spring.profiles.active=prod", "spring.liquibase.contexts=baseline")
				.run(context -> assertThat(context).hasNotFailed());
	}

	@Test
	void developmentAndOtherProfilesMayUseTheSeed() {
		for (String profile : new String[] {"development", "test", "staging"}) {
			runner().withPropertyValues("spring.profiles.active=" + profile, "spring.liquibase.contexts=baseline,dev-seed")
					.run(context -> assertThat(context).as(profile).hasNotFailed());
		}
	}
}
