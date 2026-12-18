package com.example.collectb.adc.service;

import java.util.UUID;

import org.springframework.security.core.Authentication;

/**
 * Port the issuance flow uses to confirm the caller may act on a brand's issuances (A-07, D-06). Implemented in
 * platform-api over the roles, the second factor and the brand's licence. {@code brandId} is the brand that owns the
 * template or ADC being acted on, as stored; never one taken from the request alone. The answer is point-in-time, so
 * the issuing transaction must call it inside itself. Roles and permissions come from the caller's token, so a
 * revoked grant lasts until that token expires (at most the step-up window); only the brand's licence is read live.
 */
public interface IssuanceAuthorityPolicy {

	/**
	 * Issue or retry: {@code ADC:ISSUE}, the issuer role on this brand, a fresh second factor and an ACTIVE brand.
	 *
	 * @throws org.springframework.security.access.AccessDeniedException the caller may not issue for this brand
	 * @throws BrandNotActiveException                                   the brand's licence is not ACTIVE
	 */
	void requireMayIssue(UUID brandId, Authentication authentication);

	/**
	 * Cancel: {@code ADC:CANCEL}, the issuer or brand admin role on this brand and a fresh second factor. A brand
	 * that is no longer active may still cancel, which releases the reserved serial.
	 *
	 * @throws org.springframework.security.access.AccessDeniedException the caller may not cancel for this brand
	 */
	void requireMayCancel(UUID brandId, Authentication authentication);
}
