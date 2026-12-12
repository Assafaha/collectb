package com.example.collectb.pack.service;

import org.springframework.security.core.Authentication;

/** MFA step-up for review, publish and retire; the Platform API applies the same rule as Catalog. */
public interface PackStepUpPolicy {

	boolean hasRecentStepUp(Authentication authentication);
}
