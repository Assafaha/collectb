package com.example.collectb.identity.service;

import java.util.UUID;

import com.example.collectb.outbox.model.EventType;

/** Security events of the second factor (M-07), for audit and notification consumers. Ids and counts only. */
public final class MfaEvents {

	public static final EventType FACTOR_LOCKED = new EventType("identity.mfa-factor-locked", 1);
	public static final EventType RECOVERY_CODE_USED = new EventType("identity.mfa-recovery-code-used", 1);

	public record FactorLocked(UUID userId, int lockCount, int lockMinutes) {
	}

	public record RecoveryCodeUsed(UUID userId, int codesRemaining) {
	}

	private MfaEvents() {
	}
}
