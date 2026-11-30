package com.example.collectb.collector.service;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.collector.entity.Collector;
import com.example.collectb.collector.model.CollectorEligibilityStatus;
import com.example.collectb.collector.repository.CollectorRepository;
import com.example.collectb.collector.service.CollectorEligibilityResult.Eligible;
import com.example.collectb.collector.service.CollectorEligibilityResult.IneligibilityReason;
import com.example.collectb.collector.service.CollectorEligibilityResult.Ineligible;
import com.example.collectb.collector.service.CollectorEligibilityResult.NotFound;

@Service
public class CollectorEligibilityService implements CollectorEligibilityPolicy {

	private final CollectorRepository collectorRepository;

	public CollectorEligibilityService(CollectorRepository collectorRepository) {
		this.collectorRepository = collectorRepository;
	}

	@Override
	@Transactional(readOnly = true)
	public CollectorEligibilityResult evaluate(UUID collectorId) {
		return evaluate(collectorRepository.findById(collectorId), collectorId);
	}

	@Override
	@Transactional(readOnly = true)
	public CollectorEligibilityResult evaluateByUserId(UUID userId) {
		return evaluate(collectorRepository.findByUserId(userId), userId);
	}

	private static CollectorEligibilityResult evaluate(Optional<Collector> found, UUID lookupId) {
		if (found.isEmpty()) {
			return new NotFound(lookupId);
		}
		Collector collector = found.get();
		// Account status is checked first so it is the primary reason when both fail.
		IneligibilityReason reason = switch (collector.getAccountStatus()) {
			case ACTIVE -> eligibilityReason(collector.getEligibilityStatus());
			case SUSPENDED -> IneligibilityReason.ACCOUNT_SUSPENDED;
			case CLOSED -> IneligibilityReason.ACCOUNT_CLOSED;
			case UNDER_REVIEW -> IneligibilityReason.ACCOUNT_UNDER_REVIEW;
		};
		if (reason != null) {
			return new Ineligible(collector.getCollectorId(), reason);
		}
		return new Eligible(collector.getCollectorId(), collector.getUserId());
	}

	private static IneligibilityReason eligibilityReason(CollectorEligibilityStatus status) {
		return switch (status) {
			case ELIGIBLE -> null;
			case INELIGIBLE -> IneligibilityReason.ELIGIBILITY_INELIGIBLE;
			case UNDER_REVIEW -> IneligibilityReason.ELIGIBILITY_UNDER_REVIEW;
		};
	}
}
