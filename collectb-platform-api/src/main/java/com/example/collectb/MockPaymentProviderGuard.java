package com.example.collectb;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Allows the mock payment provider, which would "confirm" sales that nobody paid for, only under the development or
 * test profile, and never together with prod or production. The same holds for sales between collectors (TR-09): they
 * stay off in production until counsel (PK-06) and the payment provider (PK-60) have answered.
 */
@Component
class MockPaymentProviderGuard implements BeanFactoryPostProcessor, EnvironmentAware {

	private Environment environment;

	@Override
	public void setEnvironment(Environment environment) {
		this.environment = environment;
	}

	@Override
	public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
		if (!environment.acceptsProfiles(Profiles.of("prod", "production"))
				&& environment.acceptsProfiles(Profiles.of("development", "test"))) {
			return;
		}
		if ("mock".equalsIgnoreCase(environment.getProperty("collectb.commerce.payment.provider", "").trim())) {
			throw new IllegalStateException(
					"The mock payment provider is only for the development and test profiles");
		}
		if ("true".equalsIgnoreCase(environment.getProperty("collectb.market.enabled", "").trim())) {
			throw new IllegalStateException(
					"Sales between collectors are only for the development and test profiles");
		}
	}
}
