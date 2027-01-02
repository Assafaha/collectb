package com.example.collectb.collector.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.audit.model.AuditAction;
import com.example.collectb.audit.model.AuditActor;
import com.example.collectb.audit.model.AuditEvent;
import com.example.collectb.audit.model.AuditOutcome;
import com.example.collectb.audit.model.AuditState;
import com.example.collectb.audit.service.AuditWriter;
import com.example.collectb.collector.entity.Collector;
import com.example.collectb.collector.entity.CollectorStatusChange;
import com.example.collectb.collector.model.CollectorAccountStatus;
import com.example.collectb.collector.model.CollectorStatusChangeSource;
import com.example.collectb.collector.model.CollectorSuspensionSource;
import com.example.collectb.collector.repository.CollectorRepository;
import com.example.collectb.collector.repository.CollectorStatusChangeRepository;

@Service
public class CollectorService {

	private static final Logger log = LoggerFactory.getLogger(CollectorService.class);

	static final int MAX_REASON_LENGTH = 1000;

	private final CollectorRepository collectorRepository;
	private final CollectorStatusChangeRepository statusChangeRepository;
	private final CollectorIdentityStatusPort identityStatusPort;
	private final AuditWriter audit;

	public CollectorService(CollectorRepository collectorRepository,
			CollectorStatusChangeRepository statusChangeRepository, CollectorIdentityStatusPort identityStatusPort,
			AuditWriter audit) {
		this.audit = audit;
		this.collectorRepository = collectorRepository;
		this.statusChangeRepository = statusChangeRepository;
		this.identityStatusPort = identityStatusPort;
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
	 * never lifted by an Identity change: ACTIVE is restored only from an Identity-sourced SUSPENDED (not from an
	 * admin suspension, UNDER_REVIEW or CLOSED), SUSPENDED is applied only to an ACTIVE collector, and CLOSED
	 * applies from any state. Every actual change is recorded.
	 */
	@Transactional
	public void syncAccountStatus(UUID userId, CollectorAccountStatus status) {
		collectorRepository.findByUserIdForUpdate(userId).ifPresent(collector -> {
			CollectorAccountStatus current = collector.getAccountStatus();
			boolean change = switch (status) {
				case ACTIVE -> current == CollectorAccountStatus.SUSPENDED
						&& collector.getSuspensionSource() != CollectorSuspensionSource.ADMIN;
				case SUSPENDED -> current == CollectorAccountStatus.ACTIVE;
				case CLOSED -> current != CollectorAccountStatus.CLOSED;
				case UNDER_REVIEW -> false;
			};
			if (change) {
				apply(collector, status, CollectorSuspensionSource.IDENTITY, CollectorStatusChangeSource.IDENTITY_SYNC,
						null, "Followed the Identity account status (" + status + ")");
			}
		});
	}

	/**
	 * The collector's own birth date, country and state. The birth date can be given once (a different one later is
	 * refused); leaving it out keeps the confirmed one. The place can change at any time. Only the ids are logged.
	 */
	@Transactional
	public Collector declareDetails(UUID userId, LocalDate birthDate, String country, String region) {
		Collector collector = collectorRepository.findByUserIdForUpdate(userId)
				.orElseThrow(() -> new CollectorNotFoundException("Collector profile not found"));
		// a suspended or closed account cannot move its place to pass a later location check
		if (collector.getAccountStatus() != CollectorAccountStatus.ACTIVE) {
			throw new CollectorStatusTransitionException(
					"Only an ACTIVE collector can change their details (current: " + collector.getAccountStatus() + ")");
		}
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		if (collector.getBirthDate() == null) {
			if (birthDate == null) {
				throw new InvalidProfileDetailsException("The birth date is required");
			}
			ProfileDetails.birthDate(birthDate, today);
		}
		else if (birthDate != null && !birthDate.equals(collector.getBirthDate())) {
			throw new BirthDateLockedException();
		}
		String code = ProfileDetails.country(country);
		collector.declareDetails(birthDate, code, ProfileDetails.region(code, region), Instant.now());
		log.info("Collector declared profile details collectorId={}", collector.getCollectorId());
		return collector;
	}

	/** Admin suspension: ACTIVE only. Recorded as an ADMIN hold that an Identity reactivation does not lift. */
	@Transactional
	public Collector suspend(UUID collectorId, UUID actorUserId, String reason) {
		String trimmed = validReason(reason);
		Collector collector = lock(collectorId);
		if (collector.getAccountStatus() != CollectorAccountStatus.ACTIVE) {
			throw new CollectorStatusTransitionException(
					"Only an ACTIVE collector can be suspended (current: " + collector.getAccountStatus() + ")");
		}
		apply(collector, CollectorAccountStatus.SUSPENDED, CollectorSuspensionSource.ADMIN,
				CollectorStatusChangeSource.ADMIN, actorUserId, trimmed);
		return collector;
	}

	/**
	 * Admin reinstatement of an admin-suspended collector. An Identity-sourced suspension is lifted by
	 * reactivating the user, and a collector is not reinstated while the user's login account is not ACTIVE.
	 */
	@Transactional
	public Collector reinstate(UUID collectorId, UUID actorUserId, String reason) {
		String trimmed = validReason(reason);
		Collector collector = lock(collectorId);
		if (collector.getAccountStatus() != CollectorAccountStatus.SUSPENDED) {
			throw new CollectorStatusTransitionException(
					"Only a SUSPENDED collector can be reinstated (current: " + collector.getAccountStatus() + ")");
		}
		if (collector.getSuspensionSource() != CollectorSuspensionSource.ADMIN) {
			throw new CollectorStatusTransitionException(
					"The collector was suspended with the user account; reactivate the user instead");
		}
		if (!identityStatusPort.isAccountActive(collector.getUserId())) {
			throw new CollectorStatusTransitionException(
					"The user account is not active; reactivate the user before reinstating the collector");
		}
		apply(collector, CollectorAccountStatus.ACTIVE, null, CollectorStatusChangeSource.ADMIN, actorUserId, trimmed);
		return collector;
	}

	/** Admin close: allowed from ACTIVE, SUSPENDED and UNDER_REVIEW. CLOSED is final. */
	@Transactional
	public Collector close(UUID collectorId, UUID actorUserId, String reason) {
		String trimmed = validReason(reason);
		Collector collector = lock(collectorId);
		if (collector.getAccountStatus() == CollectorAccountStatus.CLOSED) {
			throw new CollectorStatusTransitionException("The collector is already CLOSED");
		}
		apply(collector, CollectorAccountStatus.CLOSED, null, CollectorStatusChangeSource.ADMIN, actorUserId, trimmed);
		return collector;
	}

	@Transactional(readOnly = true)
	public List<CollectorStatusChange> getStatusHistory(UUID collectorId) {
		if (!collectorRepository.existsById(collectorId)) {
			throw new CollectorNotFoundException("Collector not found");
		}
		return statusChangeRepository.findByCollectorIdOrderByChangedAtAsc(collectorId);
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

	private Collector lock(UUID collectorId) {
		return collectorRepository.findByIdForUpdate(collectorId)
				.orElseThrow(() -> new CollectorNotFoundException("Collector not found"));
	}

	private static String validReason(String reason) {
		String trimmed = reason == null ? "" : reason.trim();
		if (trimmed.isEmpty()) {
			throw new InvalidStatusChangeReasonException("A reason is required");
		}
		if (trimmed.length() > MAX_REASON_LENGTH) {
			throw new InvalidStatusChangeReasonException("The reason must be at most " + MAX_REASON_LENGTH + " characters");
		}
		return trimmed;
	}

	/** Changes the status and appends the history row in the caller's transaction; the reason is not logged. */
	private void apply(Collector collector, CollectorAccountStatus to, CollectorSuspensionSource suspensionSource,
			CollectorStatusChangeSource source, UUID actorUserId, String reason) {
		CollectorAccountStatus from = collector.getAccountStatus();
		collector.changeAccountStatus(to, suspensionSource);
		collectorRepository.save(collector);
		statusChangeRepository
				.save(new CollectorStatusChange(collector.getCollectorId(), from, to, source, actorUserId, reason));
		if (source == CollectorStatusChangeSource.ADMIN) { // a change that follows the user is recorded with the user
			audit.record(AuditEvent
					.of(AuditAction.USER_STATUS_CHANGED, AuditOutcome.SUCCESS, AuditActor.user(actorUserId))
					.on("COLLECTOR", collector.getCollectorId())
					.changed(AuditState.of("status", from.name()), AuditState.of("status", to.name())));
		}
		log.info("Collector status change collectorId={} from={} to={} source={} actor={}", collector.getCollectorId(),
				from, to, source, actorUserId);
	}
}
