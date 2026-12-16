package com.example.collectb.brand.web;

import java.math.BigDecimal;
import java.time.Instant;

import com.example.collectb.brand.model.PayoutSchedule;
import com.example.collectb.brand.service.NewCommercialTerms;
import com.fasterxml.jackson.annotation.JsonAnySetter;

/**
 * The body for a new contract version. A version cannot be edited or removed, so input is read strictly: a mistyped
 * field name or a fraction where a whole number belongs is refused instead of being dropped or rounded.
 */
public record AddCommercialTermsRequest(BigDecimal platformFeeBps, String payoutCurrency,
		BigDecimal minimumPayoutMinor, BigDecimal holdMinutes, PayoutSchedule payoutSchedule, BigDecimal reserveDays,
		Instant effectiveFrom, BigDecimal reserveBps) {

	@JsonAnySetter
	void rejectUnknown(String name, Object value) {
		throw new IllegalArgumentException("Unknown field: " + name);
	}

	public NewCommercialTerms toNewTerms() {
		return new NewCommercialTerms(toInt("platformFeeBps", platformFeeBps), payoutCurrency,
				toLong("minimumPayoutMinor", minimumPayoutMinor), toInt("holdMinutes", holdMinutes), payoutSchedule,
				toInt("reserveDays", reserveDays), effectiveFrom, toInt("reserveBps", reserveBps));
	}

	private static Integer toInt(String field, BigDecimal value) {
		try {
			return value == null ? null : value.intValueExact();
		}
		catch (ArithmeticException e) {
			throw new IllegalArgumentException(field + " must be a whole number");
		}
	}

	private static Long toLong(String field, BigDecimal value) {
		try {
			return value == null ? null : value.longValueExact();
		}
		catch (ArithmeticException e) {
			throw new IllegalArgumentException(field + " must be a whole number");
		}
	}
}
