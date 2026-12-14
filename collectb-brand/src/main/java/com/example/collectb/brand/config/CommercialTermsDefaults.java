package com.example.collectb.brand.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import com.example.collectb.brand.model.PayoutSchedule;

/**
 * Platform-wide defaults for brand commercial terms (decision PK-02). There is deliberately no default platform fee,
 * payout currency or payout threshold: those come from the brand's contract.
 */
@ConfigurationProperties("collectb.brand.terms.defaults")
public record CommercialTermsDefaults(
		@DefaultValue("10") int holdMinutes,
		@DefaultValue("MONTHLY") PayoutSchedule payoutSchedule,
		@DefaultValue("14") int reserveDays,
		@DefaultValue("10000") int reserveBps) {

	/** The allowed checkout hold, long enough for a payment with 3-D Secure redirects. */
	public static final int MIN_HOLD_MINUTES = 5;
	public static final int MAX_HOLD_MINUTES = 30;
	public static final int MAX_RESERVE_DAYS = 365;

	public CommercialTermsDefaults {
		requireHold(holdMinutes);
		requireReserve(reserveDays);
		requireReserveShare(reserveBps);
	}

	public static void requireReserveShare(int bps) {
		if (bps < 0 || bps > 10_000) {
			throw new IllegalArgumentException("reserveBps must be between 0 and 10000");
		}
	}

	public static void requireHold(int minutes) {
		if (minutes < MIN_HOLD_MINUTES || minutes > MAX_HOLD_MINUTES) {
			throw new IllegalArgumentException(
					"holdMinutes must be between " + MIN_HOLD_MINUTES + " and " + MAX_HOLD_MINUTES);
		}
	}

	public static void requireReserve(int days) {
		if (days < 0 || days > MAX_RESERVE_DAYS) {
			throw new IllegalArgumentException("reserveDays must be between 0 and " + MAX_RESERVE_DAYS);
		}
	}
}
