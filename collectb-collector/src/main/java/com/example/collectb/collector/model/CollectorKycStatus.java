package com.example.collectb.collector.model;

/**
 * Mirrors {@code collector.kyc_status}. Informational in the MVP: it does not gate ADC
 * eligibility. Keep in sync with the CHECK constraint in {@code 003-collector.xml}.
 */
public enum CollectorKycStatus {
	NOT_STARTED,
	PENDING,
	VERIFIED,
	REJECTED
}
