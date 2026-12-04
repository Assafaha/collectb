package com.example.collectb.adc.model;

import java.util.EnumSet;
import java.util.Set;

/**
 * Progress of the on-chain proof for an ADC (decision D-02), kept apart from the business status.
 * Keep in sync with {@code ck_adc_mint_status} in 008-adc.xml.
 */
public enum MintStatus {
	NOT_SUBMITTED, SUBMITTED, CONFIRMED, FAILED;

	/** The statuses this one may move to. {@code CONFIRMED} is terminal. */
	public Set<MintStatus> allowedNext() {
		return switch (this) {
			case NOT_SUBMITTED -> EnumSet.of(SUBMITTED);
			case SUBMITTED -> EnumSet.of(CONFIRMED, FAILED);
			case FAILED -> EnumSet.of(SUBMITTED);
			case CONFIRMED -> EnumSet.noneOf(MintStatus.class);
		};
	}

	public boolean canTransitionTo(MintStatus next) {
		return allowedNext().contains(next);
	}
}
