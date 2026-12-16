package com.example.collectb.blockchain.model;

import java.util.EnumSet;
import java.util.Set;

/**
 * Where a mint stands, as far as the platform may rely on it (D-03: an accepted submission is never final).
 *
 * <p>{@link #SUBMITTED} the chain side accepted the request, nothing seen on-chain yet; {@link #CONFIRMING} the
 * transaction was seen but has fewer confirmations than the configured N; {@link #CONFIRMED} final: at least N
 * confirmations (and, with a real provider, its completion event); {@link #FAILED} definitively not minted, a new
 * submission needs a new idempotency key; {@link #REVERTED} a transaction that was seen was dropped (reorganisation),
 * the chain side includes it again, so the mint is next seen as SUBMITTED, CONFIRMING or CONFIRMED, under a new
 * transaction hash.
 *
 * <p>Allowed moves: SUBMITTED to CONFIRMING, CONFIRMED (seen and final at once) or FAILED; CONFIRMING to CONFIRMED,
 * REVERTED or FAILED; REVERTED to SUBMITTED, CONFIRMING, CONFIRMED or FAILED. CONFIRMED and FAILED are final.
 */
public enum MintState {

	SUBMITTED, CONFIRMING, CONFIRMED, FAILED, REVERTED;

	public Set<MintState> allowedNext() {
		return switch (this) {
			case SUBMITTED -> EnumSet.of(CONFIRMING, CONFIRMED, FAILED);
			case CONFIRMING -> EnumSet.of(CONFIRMED, REVERTED, FAILED);
			case REVERTED -> EnumSet.of(SUBMITTED, CONFIRMING, CONFIRMED, FAILED);
			case CONFIRMED, FAILED -> EnumSet.noneOf(MintState.class);
		};
	}

	public boolean canMoveTo(MintState next) {
		return allowedNext().contains(next);
	}

	/** Whether nothing more will change. Only CONFIRMED may be treated as "minted". */
	public boolean isFinal() {
		return this == CONFIRMED || this == FAILED;
	}
}
