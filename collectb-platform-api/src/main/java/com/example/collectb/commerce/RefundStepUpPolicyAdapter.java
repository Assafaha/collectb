package com.example.collectb.commerce;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import com.example.collectb.catalog.security.CatalogStepUpAuthorizationService;
import com.example.collectb.commerce.service.RefundStepUpPolicy;

/** Refunds use the catalog MFA rule, with its development-only bypass and startup guard. */
@Component("refundStepUpPolicy")
public class RefundStepUpPolicyAdapter implements RefundStepUpPolicy {

	private final CatalogStepUpAuthorizationService catalogStepUp;

	public RefundStepUpPolicyAdapter(CatalogStepUpAuthorizationService catalogStepUp) {
		this.catalogStepUp = catalogStepUp;
	}

	@Override
	public boolean hasRecentStepUp(Authentication authentication) {
		return catalogStepUp.hasRecentStepUp(authentication);
	}
}
