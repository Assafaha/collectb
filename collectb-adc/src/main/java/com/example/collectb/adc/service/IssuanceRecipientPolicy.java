package com.example.collectb.adc.service;

import java.util.UUID;

/**
 * Port the issuance flow uses to confirm a collector may receive an ADC. Implemented in platform-api over the
 * Collector eligibility policy. The answer is point-in-time, so the issuing transaction must call it again
 * inside itself rather than trust an earlier check.
 */
public interface IssuanceRecipientPolicy {

	/**
	 * @throws RecipientNotFoundException   no collector with this id
	 * @throws RecipientIneligibleException the collector exists but may not receive an ADC
	 */
	void requireEligible(UUID collectorId);
}
