package com.example.collectb.catalog.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.slf4j.LoggerFactory;

@Component("catalogStepUpAuthorizationService")
public class CatalogStepUpAuthorizationService {

	private final boolean mfaRequired;
	private final java.time.Duration window;

	public CatalogStepUpAuthorizationService(Environment environment) {
		boolean bypass = environment.getProperty("collectb.catalog.allow-development-mfa-bypass", Boolean.class, false);
		if (bypass && (!environment.acceptsProfiles(Profiles.of("development"))
				|| environment.acceptsProfiles(Profiles.of("prod", "production")))) {
			throw new IllegalStateException("Catalog MFA bypass is allowed only in the development profile, never Production");
		}
		mfaRequired = !bypass;
		window = java.time.Duration.parse(environment.getProperty("collectb.security.step-up-window", "PT10M"));
		if (bypass) {
			LoggerFactory.getLogger(CatalogStepUpAuthorizationService.class)
					.warn("Catalog MFA bypass enabled for development. MFA is mandatory for Production.");
		}
	}

	public boolean isMfaRequired() {
		return mfaRequired;
	}

	public boolean hasRecentStepUp(Authentication authentication) {
		if (!mfaRequired) {
			return authentication != null && authentication.isAuthenticated()
					&& authentication instanceof JwtAuthenticationToken;
		}
		if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)) {
			return false;
		}
		String strength = jwtAuthentication.getToken().getClaimAsString("auth_strength");
		if (!("mfa".equalsIgnoreCase(strength) || "mfa_pwd".equalsIgnoreCase(strength))) {
			return false;
		}
		// recent (D-09): judged by when the second factor was verified, not by the age of the token
		Object verifiedAt = jwtAuthentication.getToken().getClaims().get("mfa_at");
		long at;
		if (verifiedAt instanceof Number number) {
			at = number.longValue();
		}
		else if (verifiedAt instanceof java.time.Instant instant) {
			at = instant.getEpochSecond();
		}
		else {
			return false;
		}
		long now = java.time.Instant.now().getEpochSecond();
		return at <= now + 5 && now - at <= window.toSeconds();
	}
}
