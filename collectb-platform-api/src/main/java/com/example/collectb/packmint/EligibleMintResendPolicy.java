package com.example.collectb.packmint;

import java.util.Collection;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.adc.service.PackMintService;
import com.example.collectb.blockchain.service.MintResendPolicy;
import com.example.collectb.collector.service.CollectorEligibilityPolicy;
import com.example.collectb.collector.service.CollectorEligibilityResult;

/** A stored mint is re-sent only while every collector its cards were issued to is eligible (PK-34e). */
@Component
public class EligibleMintResendPolicy implements MintResendPolicy {

	private final PackMintService mints;
	private final CollectorEligibilityPolicy eligibility;

	public EligibleMintResendPolicy(PackMintService mints, CollectorEligibilityPolicy eligibility) {
		this.mints = mints;
		this.eligibility = eligibility;
	}

	@Override
	public boolean mayResend(Collection<UUID> adcIds) {
		return mints.initialCollectors(adcIds).stream()
				.allMatch(collector -> eligibility.evaluate(collector) instanceof CollectorEligibilityResult.Eligible);
	}
}
