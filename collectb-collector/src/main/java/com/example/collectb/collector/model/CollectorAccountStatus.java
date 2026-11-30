package com.example.collectb.collector.model;

/**
 * Mirrors {@code collector.account_status}. Keep in sync with the CHECK constraint in
 * {@code 003-collector.xml}. This is independent of the Identity
 * {@code platform_user.account_status}; the two are not synchronized.
 */
public enum CollectorAccountStatus {
	ACTIVE,
	SUSPENDED,
	CLOSED,
	UNDER_REVIEW
}
