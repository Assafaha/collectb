package com.example.collectb.adc;

import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import com.example.collectb.adc.service.BrandNotActiveException;
import com.example.collectb.adc.service.IssuanceAuthorityPolicy;
import com.example.collectb.brand.model.BrandLicenseStatus;
import com.example.collectb.brand.service.BrandService;
import com.example.collectb.catalog.security.CatalogStepUpAuthorizationService;
import com.example.collectb.identity.security.BrandScopeAuthorizationService;

/**
 * Issuance authority (A-07, D-06). The permissions in a token are not tied to a brand, so each check also asks for the
 * role on the brand itself. The second factor follows the catalog rule, including its development-only bypass. The
 * brand is looked up only after the caller has proven a role on it, so others learn nothing about it.
 */
@Component
public class IssuanceAuthorityAdapter implements IssuanceAuthorityPolicy {

	private final BrandScopeAuthorizationService brandScope;
	private final CatalogStepUpAuthorizationService stepUp;
	private final BrandService brandService;

	public IssuanceAuthorityAdapter(BrandScopeAuthorizationService brandScope, CatalogStepUpAuthorizationService stepUp,
			BrandService brandService) {
		this.brandScope = brandScope;
		this.stepUp = stepUp;
		this.brandService = brandService;
	}

	@Override
	public void requireMayIssue(UUID brandId, Authentication authentication) {
		require(brandId, authentication, "ADC:ISSUE", "BRAND_ISSUER");
		if (brandService.getBrand(brandId).getLicenseStatus() != BrandLicenseStatus.ACTIVE) {
			throw new BrandNotActiveException(brandId);
		}
	}

	@Override
	public void requireMayCancel(UUID brandId, Authentication authentication) {
		require(brandId, authentication, "ADC:CANCEL", "BRAND_ISSUER", "BRAND_ADMIN");
	}

	private void require(UUID brandId, Authentication authentication, String permission, String... roles) {
		boolean allowed = brandScope.hasBrandRole(authentication, brandId, roles)
				&& authentication.getAuthorities().stream().anyMatch(a -> permission.equals(a.getAuthority()))
				&& stepUp.hasRecentStepUp(authentication);
		if (!allowed) {
			throw new AccessDeniedException("Not allowed for this brand: " + permission);
		}
	}
}
