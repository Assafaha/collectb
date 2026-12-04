package com.example.collectb.adc;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.adc.service.IssuanceRecipientPolicy;
import com.example.collectb.adc.service.RecipientIneligibleException;
import com.example.collectb.adc.service.RecipientNotFoundException;
import com.example.collectb.collector.service.CollectorEligibilityPolicy;
import com.example.collectb.collector.service.CollectorEligibilityResult;

/** ADC-side recipient check (A-08) over the Collector eligibility policy, keeping not-found and ineligible distinct. */
@Component
public class IssuanceRecipientAdapter implements IssuanceRecipientPolicy {

	private final CollectorEligibilityPolicy eligibilityPolicy;

	public IssuanceRecipientAdapter(CollectorEligibilityPolicy eligibilityPolicy) {
		this.eligibilityPolicy = eligibilityPolicy;
	}

	@Override
	public void requireEligible(UUID collectorId) {
		switch (eligibilityPolicy.evaluate(collectorId)) {
			case CollectorEligibilityResult.Eligible e -> {
			}
			case CollectorEligibilityResult.NotFound n -> throw new RecipientNotFoundException(collectorId);
			case CollectorEligibilityResult.Ineligible i ->
				throw new RecipientIneligibleException(collectorId, i.reason().name());
		}
	}
}
