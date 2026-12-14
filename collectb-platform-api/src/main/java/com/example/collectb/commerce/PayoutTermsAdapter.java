package com.example.collectb.commerce;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.brand.service.BrandCommercialTermsPort;
import com.example.collectb.brand.service.CommercialTerms;
import com.example.collectb.commerce.service.PayoutTermsPort;

/** Commerce's view of the brand contract for payouts. */
@Component
public class PayoutTermsAdapter implements PayoutTermsPort {

	private final BrandCommercialTermsPort brandTerms;

	public PayoutTermsAdapter(BrandCommercialTermsPort brandTerms) {
		this.brandTerms = brandTerms;
	}

	@Override
	public Reserve reserveOf(UUID brandId, UUID termsId) {
		CommercialTerms terms = brandTerms.version(brandId, termsId);
		return new Reserve(terms.reserveBps(), terms.reserveDays());
	}

	@Override
	public Optional<Payout> currentPayout(UUID brandId) {
		CommercialTerms terms = brandTerms.termsAt(brandId, Instant.now());
		return terms.fromContract()
				? Optional.of(new Payout(terms.payoutCurrency(), terms.minimumPayoutMinor()))
				: Optional.empty();
	}
}
