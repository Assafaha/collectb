package com.example.collectb.commerce.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.commerce.entity.CheckoutRefusal;
import com.example.collectb.commerce.repository.CheckoutRefusalRepository;

/**
 * Writes the refusal in a transaction of its own, so it stays when the checkout that was refused rolls back. One row
 * per collector and reason in ten minutes: the audit shows who was refused and why, not every retry.
 */
@Service
public class CheckoutRefusalRecorder {

	private final CheckoutRefusalRepository refusals;

	public CheckoutRefusalRecorder(CheckoutRefusalRepository refusals) {
		this.refusals = refusals;
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void record(UUID collectorId, BuyerRestrictedException.Reason reason, String country, String region) {
		// a buyer who keeps trying, and the payment rechecks, add one row per reason in a while, not one per try
		if (!refusals.existsByCollectorIdAndReasonAndCreatedAtAfter(collectorId, reason.name(),
				java.time.Instant.now().minus(10, java.time.temporal.ChronoUnit.MINUTES))) {
			refusals.save(new CheckoutRefusal(collectorId, reason.name(), country, region));
		}
	}
}
