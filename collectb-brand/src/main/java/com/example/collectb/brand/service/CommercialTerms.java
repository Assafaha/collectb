package com.example.collectb.brand.service;

import java.time.Instant;
import java.util.UUID;

import com.example.collectb.brand.model.PayoutSchedule;

/**
 * The terms that apply to a brand at some instant. When the brand has no contract version yet, {@code termsId} and the
 * contract-only values (fee, currency, threshold) are {@code null}: a caller moving money must refuse to proceed
 * without them rather than assume zero.
 */
public record CommercialTerms(UUID brandId, UUID termsId, Instant effectiveFrom, int holdMinutes,
		Integer platformFeeBps, PayoutSchedule payoutSchedule, String payoutCurrency, Long minimumPayoutMinor,
		int reserveDays, int reserveBps) {

	public boolean fromContract() {
		return termsId != null;
	}
}
