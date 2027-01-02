package com.example.collectb.audit.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** One entry of the audit log as it was written, with the source it came from. */
public record AuditEntry(UUID id, Instant occurredAt, String action, String outcome, String actorType, String actorId,
		String objectType, String objectId, UUID brandId, String sourceIp, String userAgent, UUID correlationId,
		Map<String, List<String>> before, Map<String, List<String>> after) {
}
