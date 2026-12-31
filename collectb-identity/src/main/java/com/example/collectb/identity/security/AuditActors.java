package com.example.collectb.identity.security;

import java.util.UUID;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.example.collectb.audit.model.AuditActor;

/** Who is acting now, for the audit log: by id, never by name, because a sign-in name is an e-mail address. */
public final class AuditActors {

	private AuditActors() {
	}

	/** The signed-in user; the system when nobody is signed in at all, such as in a job. */
	public static AuditActor current() {
		return of(SecurityContextHolder.getContext().getAuthentication());
	}

	public static AuditActor of(Authentication authentication) {
		if (authentication == null) {
			return AuditActor.system();
		}
		if (authentication instanceof AnonymousAuthenticationToken) {
			return AuditActor.unknown();
		}
		if (authentication.getPrincipal() instanceof PlatformUserPrincipal principal) {
			return AuditActor.user(principal.getUserId());
		}
		String id = authentication instanceof JwtAuthenticationToken jwt ? jwt.getToken().getClaimAsString("user_id")
				: authentication.getName();
		try {
			return id == null ? AuditActor.unknown() : AuditActor.user(UUID.fromString(id));
		}
		catch (IllegalArgumentException ex) {
			return AuditActor.unknown();
		}
	}
}
