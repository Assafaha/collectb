package com.example.collectb.collector.model;

/**
 * Mirrors {@code collector.eligibility_status}. Keep in sync with the CHECK constraint in
 * {@code 003-collector.xml}.
 */
public enum CollectorEligibilityStatus {
	ELIGIBLE,
	INELIGIBLE,
	UNDER_REVIEW
}
