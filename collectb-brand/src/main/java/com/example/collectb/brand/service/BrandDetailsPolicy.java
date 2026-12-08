package com.example.collectb.brand.service;

import java.util.UUID;

import org.springframework.security.core.Authentication;

/** Who may see a brand's internal details. Implemented where role assignments are visible (the Platform API). */
public interface BrandDetailsPolicy {

	/** @param authentication the caller, or {@code null} when the request is anonymous */
	boolean maySeeDetails(Authentication authentication, UUID brandId);
}
