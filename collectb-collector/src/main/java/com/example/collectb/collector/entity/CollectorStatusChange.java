package com.example.collectb.collector.entity;

import java.time.Instant;
import java.util.UUID;

import com.example.collectb.collector.model.CollectorAccountStatus;
import com.example.collectb.collector.model.CollectorStatusChangeSource;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Append-only record of one collector account-status change. It is kept beside the audit log (decision D-11) because
 * it holds the written reason, and that log stores no free text. Application code never updates or deletes a row.
 */
@Entity
@Table(name = "collector_status_change")
public class CollectorStatusChange {

	@Id
	@GeneratedValue
	@Column(name = "change_id")
	private UUID changeId;

	@Column(name = "collector_id", nullable = false, updatable = false)
	private UUID collectorId;

	@Enumerated(EnumType.STRING)
	@Column(name = "from_status", nullable = false, updatable = false)
	private CollectorAccountStatus fromStatus;

	@Enumerated(EnumType.STRING)
	@Column(name = "to_status", nullable = false, updatable = false)
	private CollectorAccountStatus toStatus;

	@Enumerated(EnumType.STRING)
	@Column(name = "source", nullable = false, updatable = false)
	private CollectorStatusChangeSource source;

	@Column(name = "actor_user_id", updatable = false)
	private UUID actorUserId;

	@Column(name = "reason", nullable = false, updatable = false)
	private String reason;

	@Column(name = "changed_at", nullable = false, updatable = false)
	private Instant changedAt;

	protected CollectorStatusChange() {
	}

	public CollectorStatusChange(UUID collectorId, CollectorAccountStatus fromStatus, CollectorAccountStatus toStatus,
			CollectorStatusChangeSource source, UUID actorUserId, String reason) {
		this.collectorId = collectorId;
		this.fromStatus = fromStatus;
		this.toStatus = toStatus;
		this.source = source;
		this.actorUserId = actorUserId;
		this.reason = reason;
		this.changedAt = Instant.now();
	}

	public UUID getChangeId() {
		return changeId;
	}

	public UUID getCollectorId() {
		return collectorId;
	}

	public CollectorAccountStatus getFromStatus() {
		return fromStatus;
	}

	public CollectorAccountStatus getToStatus() {
		return toStatus;
	}

	public CollectorStatusChangeSource getSource() {
		return source;
	}

	public UUID getActorUserId() {
		return actorUserId;
	}

	public String getReason() {
		return reason;
	}

	public Instant getChangedAt() {
		return changedAt;
	}
}
