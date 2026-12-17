package com.example.collectb.identity.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Whether the caller's token was issued after a second factor (claim {@code auth_strength}, D-09). */
public final class MfaStepUp {

	private MfaStepUp() {
	}

	public static boolean hasMfaStrength(Authentication authentication) {
		if (!(authentication instanceof JwtAuthenticationToken jwt)) {
			return false;
		}
		String strength = jwt.getToken().getClaimAsString("auth_strength");
		return "mfa".equalsIgnoreCase(strength) || "mfa_pwd".equalsIgnoreCase(strength);
	}
}
