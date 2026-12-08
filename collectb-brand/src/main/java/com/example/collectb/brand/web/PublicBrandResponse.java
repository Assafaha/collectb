package com.example.collectb.brand.web;

import java.util.UUID;

import com.example.collectb.brand.entity.Brand;

/**
 * What anyone may see of a brand, signed in or not. Licensing state, the creator and the timestamps (which move with
 * licensing changes) are internal and stay in {@link BrandResponse}.
 */
public record PublicBrandResponse(UUID brandId, String brandCode, String name, String description) {

	public static PublicBrandResponse from(Brand brand) {
		return new PublicBrandResponse(brand.getBrandId(), brand.getBrandCode(), brand.getName(), brand.getDescription());
	}
}
