package com.example.collectb.identity.security;

import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.authentication.event.LogoutSuccessEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenRevocationAuthenticationToken;
import org.springframework.stereotype.Component;

import com.example.collectb.audit.model.AuditAction;
import com.example.collectb.audit.model.AuditActor;
import com.example.collectb.audit.model.AuditEvent;
import com.example.collectb.audit.model.AuditOutcome;
import com.example.collectb.audit.model.AuditState;
import com.example.collectb.audit.service.AuditWriter;
import com.example.collectb.identity.entity.PlatformUser;
import com.example.collectb.identity.repository.PlatformUserRepository;

/**
 * Writes sign-ins, sign-outs and tokens to the audit log (E-04). It listens to Spring Security's own events, so the
 * hosted login page and the login API are covered by the same code. The same events fire for every API request with a
 * bearer token; those are not sign-ins and are left out.
 *
 * <p>A sign-in or a token that cannot be recorded does not happen. A refused sign-in that cannot be recorded stays
 * refused, and the loss is logged.
 */
@Component
public class SignInAuditListener {

	private static final Logger log = LoggerFactory.getLogger(SignInAuditListener.class);

	private final AuditWriter audit;
	private final PlatformUserRepository users;
	private final OAuth2AuthorizationService authorizations;

	public SignInAuditListener(AuditWriter audit, PlatformUserRepository users,
			OAuth2AuthorizationService authorizations) {
		this.audit = audit;
		this.users = users;
		this.authorizations = authorizations;
	}

	@EventListener
	public void onSuccess(AuthenticationSuccessEvent event) {
		Authentication authentication = event.getAuthentication();
		if (authentication instanceof UsernamePasswordAuthenticationToken
				&& authentication.getPrincipal() instanceof PlatformUserPrincipal user) {
			audit.recordAlone(AuditEvent
					.of(AuditAction.LOGIN_SUCCEEDED, AuditOutcome.SUCCESS, AuditActor.user(user.getUserId()))
					.on("USER", user.getUserId()));
		}
		else if (authentication instanceof OAuth2AccessTokenAuthenticationToken issued) {
			String clientId = issued.getRegisteredClient().getClientId();
			AuditState state = AuditState.of("scopes", issued.getAccessToken().getScopes());
			OAuth2Authorization authorization = authorizations.findByToken(issued.getAccessToken().getTokenValue(),
					null);
			if (claims(authorization).get("auth_strength") instanceof String strength) {
				state = state.and("authStrength", strength);
			}
			audit.recordAlone(AuditEvent
					.of(AuditAction.TOKEN_ISSUED, AuditOutcome.SUCCESS, holder(authorization, clientId))
					.on("CLIENT", clientId).changed(null, state));
		}
		else if (authentication instanceof OAuth2TokenRevocationAuthenticationToken revoked) {
			OAuth2Authorization authorization = authorizations.findByToken(revoked.getToken(), null);
			if (authorization != null) { // a token nobody knows is answered with success too
				String clientId = ((Authentication) revoked.getPrincipal()).getName();
				audit.recordAlone(AuditEvent
						.of(AuditAction.TOKEN_REVOKED, AuditOutcome.SUCCESS, holder(authorization, clientId))
						.on("CLIENT", clientId));
			}
		}
	}

	/**
	 * Who tried is not known, only which account it was about. What was typed is not stored when it is no account:
	 * people type passwords into the wrong field.
	 */
	@EventListener
	public void onFailure(AbstractAuthenticationFailureEvent event) {
		if (!(event.getAuthentication() instanceof UsernamePasswordAuthenticationToken attempt)) {
			return;
		}
		try {
			UUID account = users.findByEmail(SignInLimit.name(attempt.getName())).map(PlatformUser::getUserId).orElse(null);
			AuditEvent failed = AuditEvent.of(AuditAction.LOGIN_FAILED, AuditOutcome.FAILURE, AuditActor.unknown());
			if (event.getException() instanceof SignInLimitedException) { // the password was not looked at
				failed = failed.changed(null, AuditState.of("reason", "LIMITED"));
			}
			audit.recordAlone(account == null ? failed : failed.on("USER", account));
		}
		catch (RuntimeException ex) {
			log.error("A failed sign-in could not be written to the audit log", ex);
		}
	}

	@EventListener
	public void onLogout(LogoutSuccessEvent event) {
		// the OIDC sign-out wraps the sign-in it ends
		Object principal = event.getAuthentication().getPrincipal() instanceof Authentication ended ? ended.getPrincipal()
				: event.getAuthentication().getPrincipal();
		if (principal instanceof PlatformUserPrincipal user) {
			audit.recordAlone(AuditEvent
					.of(AuditAction.LOGOUT, AuditOutcome.SUCCESS, AuditActor.user(user.getUserId()))
					.on("USER", user.getUserId()));
		}
	}

	/** The user a token was made for, or the client when it acts for itself. */
	private static AuditActor holder(OAuth2Authorization authorization, String clientId) {
		return claims(authorization).get("user_id") instanceof String userId
				? AuditActor.user(UUID.fromString(userId)) : AuditActor.service(clientId);
	}

	private static Map<String, Object> claims(OAuth2Authorization authorization) {
		Map<String, Object> claims = authorization == null || authorization.getAccessToken() == null ? null
				: authorization.getAccessToken().getClaims();
		return claims == null ? Map.of() : claims;
	}
}
