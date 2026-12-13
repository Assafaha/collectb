package com.example.collectb.commerce;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.collector.service.CollectorEligibilityPolicy;
import com.example.collectb.collector.service.CollectorEligibilityResult;
import com.example.collectb.commerce.service.BuyerNotEligibleException;
import com.example.collectb.commerce.service.CheckoutBuyerPolicy;

@Component
public class CheckoutBuyerPolicyAdapter implements CheckoutBuyerPolicy {

	private final CollectorEligibilityPolicy eligibility;

	public CheckoutBuyerPolicyAdapter(CollectorEligibilityPolicy eligibility) {
		this.eligibility = eligibility;
	}

	@Override
	public void requireEligible(UUID collectorId) {
		if (!(eligibility.evaluate(collectorId) instanceof CollectorEligibilityResult.Eligible)) {
			throw new BuyerNotEligibleException(collectorId);
		}
	}
}
