package com.example.collectb;

import java.util.Arrays;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Keeps the development seed data (known users with a published password, a sample brand) out of production.
 * Seed changesets carry the Liquibase context {@code dev-seed}; this refuses to start the prod/production profiles
 * when that context is active, or when no context is set at all (Liquibase then runs every changeset).
 *
 * <p>It is a {@link BeanFactoryPostProcessor} so it runs before any bean is created, in particular before Liquibase,
 * so nothing is written to the database when it fails.
 */
@Component
class DevSeedDataGuard implements BeanFactoryPostProcessor, EnvironmentAware {

	static final String SEED_CONTEXT = "dev-seed";

	private Environment environment;

	@Override
	public void setEnvironment(Environment environment) {
		this.environment = environment;
	}

	@Override
	public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
		if (!environment.acceptsProfiles(Profiles.of("prod", "production"))) {
			return;
		}
		String contexts = environment.getProperty("spring.liquibase.contexts", "");
		if (contexts.isBlank()) {
			throw new IllegalStateException("spring.liquibase.contexts must be set in the production profile: "
					+ "with no contexts Liquibase runs every changeset, including the development seed data");
		}
		boolean seed = Arrays.stream(contexts.split(",")).map(String::trim).anyMatch(SEED_CONTEXT::equalsIgnoreCase);
		if (seed) {
			throw new IllegalStateException("Development seed data (Liquibase context '" + SEED_CONTEXT
					+ "') must not be enabled in the production profile");
		}
	}
}
