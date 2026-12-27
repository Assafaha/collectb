package com.example.collectb.community;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.example.collectb.collector.entity.Collector;
import com.example.collectb.collector.model.CollectorAccountStatus;
import com.example.collectb.collector.service.CollectorNotFoundException;
import com.example.collectb.collector.service.CollectorService;
import com.example.collectb.community.service.ChatParticipantPolicy;

/** Tells the community who a collector is without handing over the birth date itself. */
@Component
public class ChatParticipantPolicyAdapter implements ChatParticipantPolicy {

	private static final Duration ESTABLISHED_AFTER = Duration.ofHours(24);

	private final CollectorService collectors;
	private final int minimumAge;

	public ChatParticipantPolicyAdapter(CollectorService collectors,
			@Value("${collectb.community.min-age:13}") int minimumAge) {
		this.collectors = collectors;
		this.minimumAge = minimumAge;
	}

	@Override
	public Optional<Participant> participant(UUID userId) {
		Collector collector;
		try {
			collector = collectors.getByUserId(userId);
		}
		catch (CollectorNotFoundException none) {
			return Optional.empty();
		}
		return Optional.of(new Participant(collector.getCollectorId(),
				collector.getAccountStatus() == CollectorAccountStatus.ACTIVE, age(collector.getBirthDate()),
				collector.getNickname() != null,
				collector.getCreatedAt().isBefore(Instant.now().minus(ESTABLISHED_AFTER))));
	}

	private Age age(LocalDate birthDate) {
		if (birthDate == null) {
			return Age.UNKNOWN;
		}
		return Period.between(birthDate, LocalDate.now(ZoneOffset.UTC)).getYears() < minimumAge ? Age.TOO_YOUNG
				: Age.OLD_ENOUGH;
	}
}
