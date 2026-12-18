package com.example.collectb.users;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import com.example.collectb.catalog.security.CatalogStepUpAuthorizationService;

/**
 * Step-up for platform administration (D-09): role, permission and account administration, and brand licence
 * status. Identity and Brand name this bean in their {@code @PreAuthorize} rules; it uses the catalog MFA rule,
 * including its development-only bypass and startup guard, so there is one place that decides it.
 */
@Component("adminStepUpPolicy")
public class AdminStepUpPolicyAdapter {

	private final CatalogStepUpAuthorizationService catalogStepUp;

	public AdminStepUpPolicyAdapter(CatalogStepUpAuthorizationService catalogStepUp) {
		this.catalogStepUp = catalogStepUp;
	}

	public boolean hasRecentStepUp(Authentication authentication) {
		return catalogStepUp.hasRecentStepUp(authentication);
	}
}
