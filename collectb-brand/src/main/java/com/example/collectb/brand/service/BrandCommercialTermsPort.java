package com.example.collectb.brand.service;

import java.time.Instant;
import java.util.UUID;

/**
 * How other contexts (commerce) learn a brand's terms. Internal, with no end-user authorization of its own; the caller
 * authorizes the operation it is performing and keeps a snapshot of what it used.
 */
public interface BrandCommercialTermsPort {

	/** @throws BrandNotFoundException no such brand */
	CommercialTerms termsAt(UUID brandId, Instant at);

	/**
	 * One contract version, which never changes, so it still says what a past sale was made under.
	 *
	 * @throws IllegalArgumentException the brand has no such version
	 */
	CommercialTerms version(UUID brandId, UUID termsId);
}
