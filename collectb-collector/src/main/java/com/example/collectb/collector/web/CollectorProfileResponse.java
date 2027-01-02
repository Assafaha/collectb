package com.example.collectb.collector.web;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.example.collectb.collector.entity.Collector;
import com.example.collectb.collector.model.CollectorAccountStatus;
import com.example.collectb.collector.model.CollectorEligibilityStatus;
import com.example.collectb.collector.model.CollectorKycStatus;
import com.example.collectb.collector.model.CollectorOnboardingStatus;
import com.example.collectb.collector.service.NicknameService;

public record CollectorProfileResponse(UUID collectorId, UUID userId, String displayName,
		CollectorAccountStatus accountStatus, CollectorKycStatus kycStatus,
		CollectorEligibilityStatus eligibilityStatus, CollectorOnboardingStatus onboardingStatus,
		Instant createdAt, Instant updatedAt, LocalDate birthDate, Instant ageConfirmedAt, String country,
		String region, String nickname, Instant nicknameChangeableFrom) {

	/** What an admin sees: whether and when the age was confirmed and where, but not the birth date itself. */
	public static CollectorProfileResponse from(Collector collector) {
		return build(collector, null);
	}

	/** The collector's own view, with their birth date. */
	public static CollectorProfileResponse forOwner(Collector collector) {
		return build(collector, collector.getBirthDate());
	}

	private static CollectorProfileResponse build(Collector collector, LocalDate birthDate) {
		return new CollectorProfileResponse(collector.getCollectorId(), collector.getUserId(),
				collector.getDisplayName(), collector.getAccountStatus(), collector.getKycStatus(),
				collector.getEligibilityStatus(), collector.getOnboardingStatus(), collector.getCreatedAt(),
				collector.getUpdatedAt(), birthDate, collector.getAgeConfirmedAt(), collector.getCountry(),
				collector.getRegion(), collector.getNickname(), NicknameService.changeableFrom(collector));
	}
}
