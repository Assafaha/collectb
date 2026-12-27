package com.example.collectb.commerce.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * What the payment provider takes for one card payment. In a sale between collectors the seller pays it, at cost: the
 * platform adds nothing (owner decision, 2026-12-27). The default is an example rate; the real one comes with the real
 * provider (PK-61).
 */
@Component
public class SaleCharge {

	private final int bps;
	private final long fixedMinor;

	public SaleCharge(@Value("${collectb.commerce.trade.charge-bps:260}") int bps,
			@Value("${collectb.commerce.trade.charge-fixed-minor:10}") long fixedMinor) {
		if (bps < 0 || bps >= 10_000 || fixedMinor < 0) {
			throw new IllegalArgumentException("The card charge must be 0 to 9999 bps and not negative");
		}
		this.bps = bps;
		this.fixedMinor = fixedMinor;
	}

	public int bps() {
		return bps;
	}

	public long fixedMinor() {
		return fixedMinor;
	}

	/** Rounded half up to the cent. */
	public long on(long priceMinor) {
		return BigDecimal.valueOf(priceMinor).multiply(BigDecimal.valueOf(bps))
				.divide(BigDecimal.valueOf(10_000), 0, RoundingMode.HALF_UP).longValueExact() + fixedMinor;
	}
}
