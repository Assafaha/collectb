package com.example.collectb.identity.security;

import java.time.Duration;
import java.time.Instant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Whether the caller's token was issued after a second factor that is still fresh (D-09): claim {@code auth_strength}
 * is {@code mfa} or {@code mfa_pwd} and claim {@code mfa_at} (epoch second) is within the step-up window. The age of
 * the token does not count. The development bypass of the catalog does not apply here.
 */
@Component
public class MfaStepUp {

	private final Duration window;

	public MfaStepUp(@Value("${collectb.security.step-up-window:PT10M}") Duration window) {
		this.window = window;
	}

	public boolean isFresh(Authentication authentication) {
		if (!(authentication instanceof JwtAuthenticationToken jwt)) {
			return false;
		}
		String strength = jwt.getToken().getClaimAsString("auth_strength");
		if (!("mfa".equalsIgnoreCase(strength) || "mfa_pwd".equalsIgnoreCase(strength))) {
			return false;
		}
		Object verifiedAt = jwt.getToken().getClaims().get("mfa_at");
		long at = verifiedAt instanceof Number number ? number.longValue()
				: verifiedAt instanceof Instant instant ? instant.getEpochSecond() : Long.MIN_VALUE;
		long now = Instant.now().getEpochSecond();
		return at != Long.MIN_VALUE && at <= now + 5 && now - at <= window.toSeconds();
	}
}
