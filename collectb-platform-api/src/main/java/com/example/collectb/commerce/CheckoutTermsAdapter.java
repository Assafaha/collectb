package com.example.collectb.commerce;

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.brand.service.BrandCommercialTermsPort;
import com.example.collectb.commerce.service.CheckoutTermsPort;

@Component
public class CheckoutTermsAdapter implements CheckoutTermsPort {

	private final BrandCommercialTermsPort brandTerms;

	public CheckoutTermsAdapter(BrandCommercialTermsPort brandTerms) {
		this.brandTerms = brandTerms;
	}

	@Override
	public Terms termsAt(UUID brandId, Instant at) {
		var terms = brandTerms.termsAt(brandId, at);
		return new Terms(terms.termsId(), terms.platformFeeBps(), terms.holdMinutes());
	}
}
