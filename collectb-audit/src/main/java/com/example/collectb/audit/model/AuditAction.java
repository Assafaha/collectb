package com.example.collectb.audit.model;

/** What the audit log records (D-11). The names are stored, so one that is in use is never renamed. */
public enum AuditAction {

	LOGIN_SUCCEEDED,
	LOGIN_FAILED,
	LOGOUT,

	/** With the client and the scopes, never the token. */
	TOKEN_ISSUED,
	TOKEN_REVOKED,

	MFA_ENROLLED,
	MFA_DISABLED,
	MFA_SUCCEEDED,
	MFA_FAILED,
	RECOVERY_CODE_USED,

	/** New codes were made and the old ones stopped working. */
	RECOVERY_CODES_REPLACED,

	USER_CREATED,
	USER_STATUS_CHANGED,

	/** The display name was changed by platform staff; neither name is stored. */
	USER_RENAMED,
	PASSWORD_CHANGED,

	/** With the role and the brand it applies to. */
	ROLE_ASSIGNED,
	ROLE_REVOKED,
	ROLE_PERMISSIONS_CHANGED,

	/** Platform staff opened somebody's personal data. */
	PRIVILEGED_READ,

	/** A signed-in user was refused, including for another brand. */
	ACCESS_DENIED,

	BRAND_STATUS_CHANGED,
	TEMPLATE_APPROVED,
	TEMPLATE_PUBLISHED,
	TEMPLATE_RETIRED,

	/** A brand asked for a card to be issued to a collector, tried a failed one again, or gave it up. */
	ADC_ISSUANCE_REQUESTED,
	ADC_ISSUANCE_RETRIED,
	ADC_ISSUANCE_CANCELLED
}
