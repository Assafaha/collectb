package com.example.collectb;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.PriorityOrdered;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Refuses to start when no profile is named (SEC-15). There is no default: a deployment that forgets its profile must not
 * run as development, with known users and pretend payments. Runs before the other guards, so its message is the one shown.
 */
@Component
class NamedProfileGuard implements BeanFactoryPostProcessor, EnvironmentAware, PriorityOrdered {

	private Environment environment;

	@Override
	public void setEnvironment(Environment environment) {
		this.environment = environment;
	}

	@Override
	public int getOrder() {
		return HIGHEST_PRECEDENCE;
	}

	@Override
	public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
		if (environment.getActiveProfiles().length == 0) {
			throw new IllegalStateException("No profile is active. Set SPRING_PROFILES_ACTIVE (or spring.profiles.active):"
					+ " production for a deployment, development on your own computer");
		}
	}
}
