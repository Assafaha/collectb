package com.example.collectb.brand.service;

import java.time.Instant;

import com.example.collectb.brand.model.PayoutSchedule;

/**
 * A new contract version. Fee, currency and threshold are required; a {@code null} hold, schedule or reserve takes the
 * platform default, and a {@code null} {@code effectiveFrom} means from now.
 */
public record NewCommercialTerms(Integer platformFeeBps, String payoutCurrency, Long minimumPayoutMinor,
		Integer holdMinutes, PayoutSchedule payoutSchedule, Integer reserveDays, Instant effectiveFrom,
		Integer reserveBps) {
}
