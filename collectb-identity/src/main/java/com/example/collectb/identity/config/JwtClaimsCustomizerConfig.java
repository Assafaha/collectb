package com.example.collectb.identity.config;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;

import com.example.collectb.identity.security.PlatformUserDetailsService;
import com.example.collectb.identity.security.PlatformUserPrincipal;

/**
 * Populates custom JWT claims for both access tokens and OIDC ID tokens, per design doc
 * section 2.2.3 "Token and Session Design": "Include stable claims for user_id, actor_type,
 * role names, permission keys, scope_type, scope_id, authentication strength, and correlation
 * ID." and "Do not expose credential details, password hashes, MFA secrets, ... in tokens."
 * (accordingly, only the {@link PlatformUserPrincipal}'s derived claims are added here - never
 * the password hash itself, which the principal only carries internally for authentication).
 * <p>
 * The claims come from the account as it is when the token is issued, not as it was at sign-in: a login session can
 * renew tokens for as long as it is used, so a suspended account gets none and a revoked grant is left out.
 */
@Configuration
public class JwtClaimsCustomizerConfig {

	/** Strength is granted only to a token whose authorization request asked for it (acr_values=mfa), never by session alone. */
	private static boolean askedForSecondFactor(JwtEncodingContext context) {
		var authorization = context.getAuthorization();
		if (authorization == null) {
			return false;
		}
		org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest request = authorization
				.getAttribute(org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest.class.getName());
		if (request == null) {
			return false;
		}
		Object acr = request.getAdditionalParameters().get("acr_values");
		return acr != null && java.util.Arrays.asList(acr.toString().trim().split("\s+")).contains("mfa");
	}

	@Bean
	public OAuth2TokenCustomizer<JwtEncodingContext> jwtCustomizer(PlatformUserDetailsService users,
			@org.springframework.beans.factory.annotation.Value("${collectb.security.step-up-window:PT10M}") java.time.Duration stepUpWindow) {
		return context -> {
			if (!(context.getPrincipal().getPrincipal() instanceof PlatformUserPrincipal signedIn)) {
				return;
			}
			boolean isAccessOrIdToken = "ACCESS_TOKEN".equalsIgnoreCase(context.getTokenType().getValue())
					|| OidcParameterNames.ID_TOKEN.equals(context.getTokenType().getValue());
			if (!isAccessOrIdToken) {
				return;
			}

			PlatformUserPrincipal user = users.findCurrent(signedIn.getUserId())
					.filter(current -> current.isEnabled() && current.isAccountNonLocked() && current.isAccountNonExpired())
					.orElseThrow(() -> new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT));

			// SEC-01: checked on the code exchange and on every refresh
			if (BrandPortalAccess.CLIENT_ID.equals(context.getRegisteredClient().getClientId())
					&& !BrandPortalAccess.allows(user)) {
				throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT);
			}

			List<Map<String, Object>> scopeGrants = user.getScopeGrants().stream()
					.map(grant -> {
						UUID scopeId = grant.scopeId();
						return Map.<String, Object>of(
								"role", grant.roleName(),
								"scope_type", grant.scopeType(),
								"scope_id", scopeId != null ? scopeId.toString() : "");
					})
					.toList();

			context.getClaims()
					.claim("user_id", user.getUserId().toString())
					.claim("actor_type", user.getActorType().name())
					.claim("roles", user.getRoleNames())
					.claim("permissions", user.getPermissionKeys())
					.claim("scopes", scopeGrants)
					// Authentication strength reflects the doc's step-up-auth requirement (2.2.3/
					// 2.2.4): "pwd" means only the password factor was verified. mfa_required
					// signals the resource server that a stronger step-up auth SHOULD be demanded
					// before privileged operations, but no actual MFA challenge/verification is
					// implemented yet - see the TODO on IdentityCredential.mfaFactorType.
					.claim("mfa_required", user.isMfaEnabled())
					.claim("correlation_id", UUID.randomUUID().toString());
			// D-09: the second factor counts for the window after it was verified, and is never renewed by a refresh.
			java.time.Instant now = java.time.Instant.now();
			// M-07: a factor that has been turned off no longer counts, however recently it was verified.
			if (askedForSecondFactor(context) && user.isMfaEnabled()
					&& signedIn.hasFreshSecondFactor(now, stepUpWindow)) {
				long verifiedAt = signedIn.getMfaVerifiedAt();
				context.getClaims().claim("auth_strength", "mfa_pwd").claim("amr", List.of("pwd", "otp"))
						.claim("mfa_at", verifiedAt).claim("acr", "mfa");
				java.time.Instant ends = java.time.Instant.ofEpochSecond(verifiedAt).plus(stepUpWindow);
				java.time.Instant current = context.getClaims().build().getExpiresAt();
				java.time.Instant clamped = ends.isBefore(now.plusSeconds(1)) ? now.plusSeconds(1) : ends;
				context.getClaims().expiresAt(current != null && current.isBefore(clamped) ? current : clamped);
			}
			else {
				context.getClaims().claim("auth_strength", "pwd").claim("amr", List.of("pwd")).claim("acr", "pwd");
			}
		};
	}
}
