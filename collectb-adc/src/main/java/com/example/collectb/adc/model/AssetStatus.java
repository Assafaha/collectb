package com.example.collectb.adc.model;

import java.util.EnumSet;
import java.util.Set;

/**
 * Lifecycle of the issued asset itself (decision D-02). Moves only once the issuance is {@code ISSUED}.
 * Keep in sync with {@code ck_adc_asset_status} in 008-adc.xml.
 */
public enum AssetStatus {
	ACTIVE, FROZEN, REVOKED, BURNED;

	/** The statuses this one may move to. {@code REVOKED} and {@code BURNED} are terminal. */
	public Set<AssetStatus> allowedNext() {
		return switch (this) {
			case ACTIVE -> EnumSet.of(FROZEN, REVOKED, BURNED);
			case FROZEN -> EnumSet.of(ACTIVE, REVOKED, BURNED);
			case REVOKED, BURNED -> EnumSet.noneOf(AssetStatus.class);
		};
	}

	public boolean canTransitionTo(AssetStatus next) {
		return allowedNext().contains(next);
	}
}
