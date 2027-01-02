package com.example.collectb.adc.model;

/** Operational state of a digital passport. Keep in sync with {@code ck_digital_passport_status}. */
public enum PassportStatus {
	ACTIVE, LOCKED, ARCHIVED, UNDER_REVIEW
}
