package com.example.collectb.audit.model;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One entry, as a caller hands it over. The log adds the id, the time, the source and the correlation id itself.
 *
 * @param objectType what was acted on, for example {@code USER} or {@code BRAND}; null when there is no object
 * @param brandId the brand it happened in, or null
 * @param before the state before the change, or null
 * @param after the state after the change, or null
 */
public record AuditEvent(AuditAction action, AuditOutcome outcome, AuditActor actor, String objectType,
		String objectId, UUID brandId, AuditState before, AuditState after) {

	private static final Pattern OBJECT_TYPE = Pattern.compile("[A-Z][A-Z_]{0,39}");

	public AuditEvent {
		Objects.requireNonNull(action, "action");
		Objects.requireNonNull(outcome, "outcome");
		Objects.requireNonNull(actor, "actor");
		if (objectType == null && objectId != null) {
			throw new IllegalArgumentException("An object id needs an object type");
		}
		if (objectType != null && !OBJECT_TYPE.matcher(objectType).matches()) {
			throw new IllegalArgumentException("Not an object type");
		}
		if (objectId != null) {
			AuditValues.requireSafe(objectId, "object id");
		}
	}

	public static AuditEvent of(AuditAction action, AuditOutcome outcome, AuditActor actor) {
		return new AuditEvent(action, outcome, actor, null, null, null, null, null);
	}

	public AuditEvent on(String type, Object id) {
		return new AuditEvent(action, outcome, actor, type, id == null ? null : id.toString(), brandId, before, after);
	}

	public AuditEvent inBrand(UUID brand) {
		return new AuditEvent(action, outcome, actor, objectType, objectId, brand, before, after);
	}

	public AuditEvent changed(AuditState from, AuditState to) {
		return new AuditEvent(action, outcome, actor, objectType, objectId, brandId, from, to);
	}
}
