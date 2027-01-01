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
 * addresses with a public host name (SEC-12): the issuer, which is written into every token, the address of the public
 * API, which goes into the metadata of a card whose artwork has no CDN address, and the origins of the two portals, to
 * which a sign-in returns (SEC-13).
 */
@Component
class PublicAddressGuard implements BeanFactoryPostProcessor, EnvironmentAware {

	static final List<String> ADDRESSES = List.of("collectb.oauth2.issuer-uri",
			"collectb.card-metadata.public-api-url");

	/** Each holds one or more origins, separated by commas. */
	static final List<String> ORIGINS = List.of("collectb.oauth2.clients.admin-origins",
			"collectb.oauth2.clients.collector-origins");

	private Environment environment;

	@Override
	public void setEnvironment(Environment environment) {
		this.environment = environment;
	}

	@Override
	public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
		if (onlyDevelopmentOrTest()) {
			return;
		}
		for (String property : ADDRESSES) {
			if (!isPublic(environment.getProperty(property, ""))) {
				throw new IllegalStateException(property + " must be set to an https address with a public host name,"
						+ " without user, query or fragment, except in the development and test profiles");
			}
		}
		for (String property : ORIGINS) {
			if (!Arrays.stream(environment.getProperty(property, "").split(",", -1)).map(String::trim)
					.allMatch(PublicAddressGuard::isPublicOrigin)) {
				throw new IllegalStateException(property + " must be set to https origins with a public host name and no"
						+ " path or :443, separated by commas, except in the development and test profiles");
			}
		}
	}

	/** Whether nothing else is active; the default profiles count when none is. */
	private boolean onlyDevelopmentOrTest() {
		String[] active = environment.getActiveProfiles().length > 0 ? environment.getActiveProfiles()
				: environment.getDefaultProfiles();
		return active.length > 0 && Arrays.stream(active)
				.allMatch(profile -> List.of("development", "test").contains(profile.trim().toLowerCase(Locale.ROOT)));
	}

	/** As a browser writes it, because the redirect address is compared exactly: no default port and no final dot. */
	private static boolean isPublicOrigin(String address) {
		return isPublic(address) && List.of("", "/").contains(URI.create(address).getRawPath())
				&& !URI.create(address).getRawAuthority().matches(".*(:443|[:.])|.*\\.:.*");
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
