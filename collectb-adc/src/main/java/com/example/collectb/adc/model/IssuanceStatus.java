package com.example.collectb.adc.model;

import java.util.EnumSet;
import java.util.Set;

/**
 * Business progress of an issuance (decision D-02). Chain progress is tracked separately in {@link MintStatus}.
 * Keep in sync with {@code ck_adc_issuance_status} in 008-adc.xml.
 */
public enum IssuanceStatus {
	PENDING_ISSUANCE, ISSUED, ISSUANCE_FAILED, CANCELLED;

	/** The statuses this one may move to. {@code ISSUED} and {@code CANCELLED} are terminal. */
	public Set<IssuanceStatus> allowedNext() {
		return switch (this) {
			case PENDING_ISSUANCE -> EnumSet.of(ISSUED, ISSUANCE_FAILED, CANCELLED);
			case ISSUANCE_FAILED -> EnumSet.of(PENDING_ISSUANCE, CANCELLED);
			case ISSUED, CANCELLED -> EnumSet.noneOf(IssuanceStatus.class);
		};
	}

	public boolean canTransitionTo(IssuanceStatus next) {
		return allowedNext().contains(next);
	}
}
