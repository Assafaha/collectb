package com.example.collectb.collector.web;

import java.time.Instant;
import java.util.UUID;

import com.example.collectb.collector.entity.CollectorStatusChange;
import com.example.collectb.collector.model.CollectorAccountStatus;
import com.example.collectb.collector.model.CollectorStatusChangeSource;

public record CollectorStatusChangeResponse(UUID changeId, CollectorAccountStatus fromStatus,
		CollectorAccountStatus toStatus, CollectorStatusChangeSource source, UUID actorUserId, String reason,
		Instant changedAt) {

	public static CollectorStatusChangeResponse from(CollectorStatusChange change) {
		return new CollectorStatusChangeResponse(change.getChangeId(), change.getFromStatus(), change.getToStatus(),
				change.getSource(), change.getActorUserId(), change.getReason(), change.getChangedAt());
	}
}
