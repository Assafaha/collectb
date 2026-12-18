package com.example.collectb;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * For fixtures: activating a brand and granting roles need a platform admin with a fresh second factor (M-04). Builds
 * that token for the user of a password-only login token.
 */
public final class SteppedUpAdmin {

	private static final Pattern USER_ID = Pattern.compile("\"user_id\":\"([^\"]+)\"");

	private SteppedUpAdmin() {
	}

	public static RequestPostProcessor of(String loginToken) {
		String claims = new String(Base64.getUrlDecoder().decode(loginToken.split("\\.")[1]), StandardCharsets.UTF_8);
		Matcher userId = USER_ID.matcher(claims);
		if (!userId.find()) {
			throw new IllegalArgumentException("token has no user_id claim");
		}
		return jwt().jwt(jwt -> jwt.claim("user_id", userId.group(1)).claim("auth_strength", "mfa_pwd")
				.claim("mfa_at", Instant.now().getEpochSecond()))
				.authorities(new SimpleGrantedAuthority("PLATFORM_BRAND:MANAGE"),
						new SimpleGrantedAuthority("PLATFORM_IDENTITY:MANAGE"));
	}
}
