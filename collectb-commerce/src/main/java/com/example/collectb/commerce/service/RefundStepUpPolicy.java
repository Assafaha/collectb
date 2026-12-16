package com.example.collectb.commerce.service;

import org.springframework.security.core.Authentication;

/** MFA step-up for refunds; the Platform API applies the same rule as Catalog. */
public interface RefundStepUpPolicy {

	boolean hasRecentStepUp(Authentication authentication);
}
