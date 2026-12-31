package com.example.collectb;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Refuses to start outside the development and test profiles unless the addresses the platform gives out are https
 * addresses with a public host name (SEC-12). Both default to this computer: the issuer is written into every token, and
 * the address of the public API into the metadata of a card whose artwork has no CDN address.
 */
@Component
class PublicAddressGuard implements BeanFactoryPostProcessor, EnvironmentAware {

	static final List<String> ADDRESSES = List.of("collectb.oauth2.issuer-uri",
			"collectb.card-metadata.public-api-url");

	private Environment environment;

	@Override
	public void setEnvironment(Environment environment) {
		this.environment = environment;
	}

	@Override
	public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
		if (!has("prod", "production") && has("development", "test")) {
			return;
		}
		for (String property : ADDRESSES) {
			if (!isPublic(environment.getProperty(property, ""))) {
				throw new IllegalStateException(property + " must be set to an https address with a public host name,"
						+ " without user, query or fragment, except in the development and test profiles");
			}
		}
	}

	/** Whether one of the names is an active profile (or the default profile when none is active), ignoring case. */
	private boolean has(String... names) {
		String[] active = environment.getActiveProfiles().length > 0 ? environment.getActiveProfiles()
				: environment.getDefaultProfiles();
		return Arrays.stream(active).anyMatch(
				profile -> Arrays.stream(names).anyMatch(name -> name.equalsIgnoreCase(profile.trim())));
	}

	private static boolean isPublic(String address) {
		URI uri;
		try {
			uri = URI.create(address);
		}
		catch (IllegalArgumentException e) {
			return false;
		}
		if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
				|| uri.getRawQuery() != null || uri.getRawFragment() != null) {
			return false;
		}
		// a name with a dot whose last part starts with a letter: neither "localhost" nor an IP address
		String host = uri.getHost().toLowerCase(Locale.ROOT);
		return host.matches("[a-z0-9.-]+\\.[a-z][a-z0-9-]*\\.?")
				&& !host.matches(".*\\.(localhost|local|localdomain|internal|svc|lan|home|corp|arpa|test|example|invalid)\\.?");
	}
}
