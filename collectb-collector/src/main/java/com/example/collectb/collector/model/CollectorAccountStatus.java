package com.example.collectb.collector.model;

/**
 * Mirrors {@code collector.account_status}. Keep in sync with the CHECK constraint in
 * {@code 003-collector.xml}. Follows the Identity {@code platform_user.account_status} (ACTIVE -> ACTIVE,
 * DELETED -> CLOSED, any other -> SUSPENDED), synchronized when an administrator changes the user's status;
 * see {@code CollectorAccountStatusAdapter} in platform-api.
 */
public enum CollectorAccountStatus {
	ACTIVE,
	SUSPENDED,
	CLOSED,
	UNDER_REVIEW
}
