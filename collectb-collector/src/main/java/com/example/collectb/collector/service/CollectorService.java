package com.example.collectb.collector.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.collector.entity.Collector;
import com.example.collectb.collector.model.CollectorAccountStatus;
import com.example.collectb.collector.repository.CollectorRepository;

@Service
public class CollectorService {

	private final CollectorRepository collectorRepository;

	public CollectorService(CollectorRepository collectorRepository) {
		this.collectorRepository = collectorRepository;
	}

	/**
	 * Creates the collector profile for a user, or returns the existing one. Joins the caller's
	 * transaction so that registration and profile creation commit or roll back together.
	 */
	@Transactional
	public Collector createForUser(UUID userId, String displayName) {
		return collectorRepository.findByUserId(userId)
				.orElseGet(() -> collectorRepository.save(new Collector(userId, displayName)));
	}

	/**
	 * Follows the user's Identity status; a user without a profile is not an error. Collector-level holds are
	 * never lifted by an Identity change: ACTIVE is restored only from SUSPENDED (not from UNDER_REVIEW or
	 * CLOSED), SUSPENDED is applied only to an ACTIVE collector, and CLOSED applies from any state.
	 */
	@Transactional
	public void syncAccountStatus(UUID userId, CollectorAccountStatus status) {
		collectorRepository.findByUserId(userId).ifPresent(collector -> {
			CollectorAccountStatus current = collector.getAccountStatus();
			boolean change = switch (status) {
				case ACTIVE -> current == CollectorAccountStatus.SUSPENDED;
				case SUSPENDED -> current == CollectorAccountStatus.ACTIVE;
				case CLOSED -> current != CollectorAccountStatus.CLOSED;
				case UNDER_REVIEW -> false;
			};
			if (change) {
				collector.changeAccountStatus(status);
				collectorRepository.save(collector);
			}
		});
	}

	@Transactional(readOnly = true)
	public Collector getByUserId(UUID userId) {
		return collectorRepository.findByUserId(userId)
				.orElseThrow(() -> new CollectorNotFoundException("Collector profile not found"));
	}

	@Transactional(readOnly = true)
	public Collector getById(UUID collectorId) {
		return collectorRepository.findById(collectorId)
				.orElseThrow(() -> new CollectorNotFoundException("Collector not found"));
	}
}
