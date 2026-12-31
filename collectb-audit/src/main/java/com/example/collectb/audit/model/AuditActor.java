package com.example.collectb.audit.model;

import java.util.Objects;
import java.util.UUID;

/** Who acted. Never a name or an e-mail address: the id leads to those for whoever may see them. */
public record AuditActor(Type type, String id) {

	public enum Type {
		USER,

		/** A client that acts for itself. */
		SERVICE,

		/** The platform, for example a scheduled job. */
		SYSTEM,

		/** Somebody we cannot identify, for example a failed login for an account that does not exist. */
		UNKNOWN
	}

	private static final AuditActor SYSTEM = new AuditActor(Type.SYSTEM, null);
	private static final AuditActor UNKNOWN = new AuditActor(Type.UNKNOWN, null);

	public AuditActor {
		Objects.requireNonNull(type, "type");
		boolean identified = type == Type.USER || type == Type.SERVICE;
		if (identified != (id != null)) {
			throw new IllegalArgumentException("An actor id belongs to a user or a service, and to those always");
		}
		if (identified) {
			AuditValues.requireSafe(id, "actor id");
		}
	}

	public static AuditActor user(UUID userId) {
		return new AuditActor(Type.USER, userId.toString());
	}

	public static AuditActor service(String clientId) {
		return new AuditActor(Type.SERVICE, clientId);
	}

	public static AuditActor system() {
		return SYSTEM;
	}

	public static AuditActor unknown() {
		return UNKNOWN;
	}
}
