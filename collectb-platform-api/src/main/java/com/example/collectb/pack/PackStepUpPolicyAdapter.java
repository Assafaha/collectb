package com.example.collectb.pack;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import com.example.collectb.catalog.security.CatalogStepUpAuthorizationService;
import com.example.collectb.pack.service.PackStepUpPolicy;

/**
 * Packs use the catalog MFA rule, including its development-only bypass and its startup guard, so there is one
 * place that decides it.
 */
@Component("packStepUpAuthorizationService")
public class PackStepUpPolicyAdapter implements PackStepUpPolicy {

	private final CatalogStepUpAuthorizationService catalogStepUp;

	public PackStepUpPolicyAdapter(CatalogStepUpAuthorizationService catalogStepUp) {
		this.catalogStepUp = catalogStepUp;
	}

	@Override
	public boolean hasRecentStepUp(Authentication authentication) {
		return catalogStepUp.hasRecentStepUp(authentication);
	}
}
