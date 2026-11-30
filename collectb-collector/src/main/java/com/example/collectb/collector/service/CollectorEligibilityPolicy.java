package com.example.collectb.collector.service;

import java.util.UUID;

/**
 * Port used by other bounded contexts (e.g. future ADC issuance) to ask whether a collector may
 * receive an ADC. Eligible means account status ACTIVE and eligibility status ELIGIBLE; KYC and
 * onboarding status do not gate eligibility in the MVP.
 */
public interface CollectorEligibilityPolicy {

	CollectorEligibilityResult evaluate(UUID collectorId);

	CollectorEligibilityResult evaluateByUserId(UUID userId);
}
