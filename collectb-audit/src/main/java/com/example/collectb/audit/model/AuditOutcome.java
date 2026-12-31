package com.example.collectb.audit.model;

/** How the action ended. */
public enum AuditOutcome {

	SUCCESS,

	/** It was tried and did not work, for example a wrong password. */
	FAILURE,

	/** It was refused for lack of permission or scope. */
	DENIED
}
