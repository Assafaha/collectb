package com.example.collectb.custody.model;

import java.util.EnumSet;
import java.util.Set;

/**
 * Lifecycle of a custodial wallet (D-05). Only {@link #ACTIVE} wallets may receive or move assets; a wallet that is
 * {@link #CREATED} is still being set up at the provider.
 *
 * <p>Allowed moves: CREATED to ACTIVE, SUSPENDED (a freeze that arrives before the provider confirms) or CLOSED; ACTIVE to SUSPENDED or CLOSED; SUSPENDED to ACTIVE (reinstated),
 * RECOVERY_PENDING or CLOSED; RECOVERY_PENDING to ACTIVE (recovered), SUSPENDED (recovery failed or stopped) or
 * CLOSED. CLOSED is final.
 */
public enum WalletStatus {

	CREATED, ACTIVE, SUSPENDED, RECOVERY_PENDING, CLOSED;

	public Set<WalletStatus> allowedNext() {
		return switch (this) {
			case CREATED -> EnumSet.of(ACTIVE, SUSPENDED, CLOSED);
			case ACTIVE -> EnumSet.of(SUSPENDED, CLOSED);
			case SUSPENDED -> EnumSet.of(ACTIVE, RECOVERY_PENDING, CLOSED);
			case RECOVERY_PENDING -> EnumSet.of(ACTIVE, SUSPENDED, CLOSED);
			case CLOSED -> EnumSet.noneOf(WalletStatus.class);
		};
	}

	public boolean canMoveTo(WalletStatus next) {
		return allowedNext().contains(next);
	}

	/** Whether assets may be received or moved. */
	public boolean isUsable() {
		return this == ACTIVE;
	}
}
