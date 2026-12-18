package com.example.collectb.adc.service;

import java.util.UUID;

/** The brand's licence is not ACTIVE, so nothing can be issued for it. */
public class BrandNotActiveException extends RuntimeException {

	public BrandNotActiveException(UUID brandId) {
		super("Brand " + brandId + " does not have an ACTIVE license");
	}
}
