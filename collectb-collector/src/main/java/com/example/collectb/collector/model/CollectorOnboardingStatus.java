package com.example.collectb.collector.model;

/**
 * Mirrors {@code collector.onboarding_status}. Informational in the MVP: it does not gate ADC
 * eligibility. Keep in sync with the CHECK constraint in {@code 003-collector.xml}.
 */
public enum CollectorOnboardingStatus {
	NOT_STARTED,
	IN_PROGRESS,
	COMPLETED
}
