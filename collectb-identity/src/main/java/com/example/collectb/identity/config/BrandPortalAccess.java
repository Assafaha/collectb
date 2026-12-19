package com.example.collectb.identity.config;

import com.example.collectb.identity.security.PlatformUserPrincipal;

/**
 * Who may sign in to the brand and admin portal (client {@code collectb-web}): anyone holding a role that is not a
 * collector role. A collector's single sign-on session must not carry them into it (SEC-01).
 */
final class BrandPortalAccess {

	static final String CLIENT_ID = "collectb-web";

	private BrandPortalAccess() {
	}

	static boolean allows(PlatformUserPrincipal user) {
		return user.getScopeGrants().stream().anyMatch(grant -> !"COLLECTOR".equals(grant.scopeType()));
	}
}
