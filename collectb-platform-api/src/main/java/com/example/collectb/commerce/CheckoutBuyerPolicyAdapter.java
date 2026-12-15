package com.example.collectb.commerce;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.collector.entity.Collector;
import com.example.collectb.collector.service.CollectorEligibilityPolicy;
import com.example.collectb.collector.service.CollectorEligibilityResult;
import com.example.collectb.collector.service.CollectorService;
import com.example.collectb.commerce.service.BuyerNotEligibleException;
import com.example.collectb.commerce.service.BuyerRestrictedException;
import com.example.collectb.commerce.service.CheckoutBuyerPolicy;
import com.example.collectb.commerce.service.CheckoutRefusalRecorder;
import com.example.collectb.commerce.service.PurchaseRestrictionService;

@Component
public class CheckoutBuyerPolicyAdapter implements CheckoutBuyerPolicy {

	private final CollectorEligibilityPolicy eligibility;
	private final CollectorService collectors;
	private final PurchaseRestrictionService restrictions;
	private final CheckoutRefusalRecorder refusals;

	public CheckoutBuyerPolicyAdapter(CollectorEligibilityPolicy eligibility, CollectorService collectors,
			PurchaseRestrictionService restrictions, CheckoutRefusalRecorder refusals) {
		this.eligibility = eligibility;
		this.collectors = collectors;
		this.restrictions = restrictions;
		this.refusals = refusals;
	}

	@Override
	public void requireEligible(UUID collectorId) {
		if (!(eligibility.evaluate(collectorId) instanceof CollectorEligibilityResult.Eligible)) {
			throw new BuyerNotEligibleException(collectorId);
		}
		// age and place (PK-63), from what the collector declared on their profile
		Collector collector = collectors.getById(collectorId);
		var facts = new PurchaseRestrictionService.Facts(collector.getBirthDate(), collector.getCountry(),
				collector.getRegion());
		restrictions.refusalFor(facts).ifPresent(reason -> {
			refusals.record(collectorId, reason, collector.getCountry(), collector.getRegion());
			throw new BuyerRestrictedException(collectorId, reason);
		});
	}
}
