package com.example.collectb.pack;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.catalog.service.BrandCatalogPolicy;
import com.example.collectb.pack.service.PackBrandPolicy;

/** Same "brand license is ACTIVE" rule that governs catalog changes. */
@Component
public class PackBrandPolicyAdapter implements PackBrandPolicy {

	private final BrandCatalogPolicy brandCatalogPolicy;

	public PackBrandPolicyAdapter(BrandCatalogPolicy brandCatalogPolicy) {
		this.brandCatalogPolicy = brandCatalogPolicy;
	}

	@Override
	public void requireActiveBrand(UUID brandId) {
		brandCatalogPolicy.requireActiveBrand(brandId);
	}

	@Override
	public boolean isBrandActive(UUID brandId) {
		try {
			brandCatalogPolicy.requireActiveBrand(brandId);
			return true;
		}
		catch (IllegalStateException ex) {
			return false;
		}
	}
}
