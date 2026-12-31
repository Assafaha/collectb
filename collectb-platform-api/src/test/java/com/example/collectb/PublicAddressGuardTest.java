package com.example.collectb;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class PublicAddressGuardTest {

	private static void check(String profile, String property, String address) {
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles(profile.split(","));
		PublicAddressGuard.ADDRESSES.forEach(name -> environment.setProperty(name, "https://api.collectb.com"));
		environment.setProperty(property, address);
		PublicAddressGuard guard = new PublicAddressGuard();
		guard.setEnvironment(environment);
		guard.postProcessBeanFactory(null);
	}

	@Test
	void productionNeedsPublicHttpsAddresses() {
		for (String property : PublicAddressGuard.ADDRESSES) {
			for (String profile : new String[] { "prod", "production", "Prod", "staging", "development,prod" }) {
				for (String refused : new String[] { "", "http://api.collectb.com", "http://localhost:8080",
						"https://localhost", "https://LOCALHOST.", "https://api.localhost", "https://127.0.0.1:8080",
						"https://10.0.0.5", "https://[::1]", "https://api", "https://api.internal", "https://api.default.svc",
						"https://user@api.collectb.com", "https://api.collectb.com?a=b", "https://api.collectb.com#a",
						"api.collectb.com", "https://", "not an address" }) {
					assertThatThrownBy(() -> check(profile, property, refused)).as(refused)
							.isInstanceOf(IllegalStateException.class).hasMessageContaining(property);
				}
				for (String allowed : new String[] { "https://api.collectb.com", "https://api.collectb.com:8443/",
						"HTTPS://API.collectb.com/v1" }) {
					assertThatCode(() -> check(profile, property, allowed)).as(allowed).doesNotThrowAnyException();
				}
			}
			assertThatCode(() -> check("development", property, "http://localhost:8080")).doesNotThrowAnyException();
		}
	}

	/** Neither address set: the defaults of this computer must not reach production. */
	@Test
	void productionRefusesAnUnsetAddress() {
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles("production");
		environment.setProperty("collectb.oauth2.issuer-uri", "https://api.collectb.com");
		PublicAddressGuard guard = new PublicAddressGuard();
		guard.setEnvironment(environment);
		assertThatThrownBy(() -> guard.postProcessBeanFactory(null))
				.hasMessageContaining("collectb.card-metadata.public-api-url");
	}
}
