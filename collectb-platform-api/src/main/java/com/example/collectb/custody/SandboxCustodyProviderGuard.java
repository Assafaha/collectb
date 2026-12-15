package com.example.collectb.custody;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Allows the sandbox custody provider, which invents wallets that exist nowhere, only under the development or test
 * profile, and never together with prod or production (D-03: disabled in production).
 */
@Component
class SandboxCustodyProviderGuard implements BeanFactoryPostProcessor, EnvironmentAware {

	private Environment environment;

	@Override
	public void setEnvironment(Environment environment) {
		this.environment = environment;
	}

	@Override
	public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
		boolean sandbox = "sandbox".equalsIgnoreCase(environment.getProperty("collectb.custody.provider", "").trim());
		if (sandbox && (has("prod", "production") || !has("development", "test"))) {
			throw new IllegalStateException("The sandbox custody provider is only for the development and test profiles");
		}
	}

	/** Whether one of the names is an active profile (or the default profile when none is active), ignoring case. */
	private boolean has(String... names) {
		String[] active = environment.getActiveProfiles().length > 0 ? environment.getActiveProfiles()
				: environment.getDefaultProfiles();
		for (String profile : active) {
			for (String name : names) {
				if (name.equalsIgnoreCase(profile.trim())) {
					return true;
				}
			}
		}
		return false;
	}
}
