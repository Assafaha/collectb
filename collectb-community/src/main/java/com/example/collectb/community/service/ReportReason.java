package com.example.collectb.community.service;

/** Why a message was reported (CM-05). */
public enum ReportReason {
	SPAM, INSULT, HATE, THREAT, CHILD_SAFETY,
	/** About its author's name, not the message, so it never hides the message. */
	NICKNAME, OTHER;

	/** Hides the message at once, and is for the platform to decide, not the brand. */
	public boolean urgent() {
		return this == THREAT || this == CHILD_SAFETY;
	}
}
