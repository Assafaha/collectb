package com.example.collectb;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class PublicAddressGuardTest {

	private static final List<String> ALL = Stream.concat(PublicAddressGuard.ADDRESSES.stream(),
			PublicAddressGuard.ORIGINS.stream()).toList();

	private static void check(String profile, String property, String address) {
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles(profile.split(","));
		ALL.forEach(name -> environment.setProperty(name, "https://api.collectb.com"));
		environment.setProperty(property, address);
		PublicAddressGuard guard = new PublicAddressGuard();
		guard.setEnvironment(environment);
		guard.postProcessBeanFactory(null);
	}

	@Test
	void productionNeedsPublicHttpsAddresses() {
		for (String property : ALL) {
			for (String profile : new String[] { "prod", "production", "Prod", "staging", "development,prod",
					"development,staging", "test,staging" }) {
				for (String refused : new String[] { "", "http://api.collectb.com", "http://localhost:8080",
						"https://localhost", "https://LOCALHOST.", "https://api.localhost", "https://127.0.0.1:8080",
						"https://10.0.0.5", "https://[::1]", "https://api", "https://api.internal", "https://api.default.svc",
						"https://user@api.collectb.com", "https://api.collectb.com?a=b", "https://api.collectb.com#a",
						"api.collectb.com", "https://", "not an address" }) {
					assertThatThrownBy(() -> check(profile, property, refused)).as(refused)
							.isInstanceOf(IllegalStateException.class).hasMessageContaining(property);
				}
				for (String allowed : new String[] { "https://api.collectb.com", "https://api.collectb.com:8443/",
						"HTTPS://API.collectb.com" }) {
					assertThatCode(() -> check(profile, property, allowed)).as(allowed).doesNotThrowAnyException();
				}
			}
			for (String profile : new String[] { "development", "test", "development,test" }) {
				assertThatCode(() -> check(profile, property, "http://localhost:8080")).doesNotThrowAnyException();
			}
		}
	}

	/** An address may have a path, an origin may not; a portal may have several origins, and each must be public. */
	@Test
	void originsAreAListWithoutPaths() {
		assertThatCode(() -> check("prod", "collectb.oauth2.issuer-uri", "https://api.collectb.com/v1"))
				.doesNotThrowAnyException();
		for (String property : PublicAddressGuard.ORIGINS) {
			assertThatCode(() -> check("prod", property, "https://collectb.com/, https://www.collectb.com"))
					.doesNotThrowAnyException();
			for (String refused : new String[] { "https://collectb.com/app", "https://collectb.com,",
					",https://collectb.com", "https://collectb.com,http://127.0.0.1:3000", "https://collectb.com:443",
					"https://collectb.com:", "https://collectb.com.", "https://collectb.com.:8443" }) {
				assertThatThrownBy(() -> check("prod", property, refused)).as(refused)
						.isInstanceOf(IllegalStateException.class).hasMessageContaining(property);
			}
		}
	}

	/** An address that is not set at all must not reach production. */
	@Test
	void productionRefusesAnUnsetAddress() {
		for (String missing : ALL) {
			MockEnvironment environment = new MockEnvironment();
			environment.setActiveProfiles("production");
			ALL.stream().filter(name -> !name.equals(missing))
					.forEach(name -> environment.setProperty(name, "https://api.collectb.com"));
			PublicAddressGuard guard = new PublicAddressGuard();
			guard.setEnvironment(environment);
			assertThatThrownBy(() -> guard.postProcessBeanFactory(null)).hasMessageContaining(missing);
		}
	}
}
