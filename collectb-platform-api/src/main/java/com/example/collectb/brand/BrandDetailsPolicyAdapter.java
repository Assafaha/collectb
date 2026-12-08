package com.example.collectb.brand;

import java.util.UUID;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import com.example.collectb.brand.service.BrandDetailsPolicy;
import com.example.collectb.identity.security.BrandScopeAuthorizationService;

/** Internal brand details are for that brand's own members and for platform brand administrators. */
@Component
public class BrandDetailsPolicyAdapter implements BrandDetailsPolicy {

	private final BrandScopeAuthorizationService brandScope;

	public BrandDetailsPolicyAdapter(BrandScopeAuthorizationService brandScope) {
		this.brandScope = brandScope;
	}

	@Override
	public boolean maySeeDetails(Authentication authentication, UUID brandId) {
		if (authentication == null) {
			return false;
		}
		return authentication.getAuthorities().stream()
				.anyMatch(authority -> "PLATFORM_BRAND:MANAGE".equals(authority.getAuthority()))
				|| brandScope.hasBrandRole(authentication, brandId, "BRAND_ADMIN", "BRAND_EDITOR", "BRAND_VIEWER");
	}
}
