package com.example.collectb.community.service;

/** What the moderation log records (CM-06). */
public enum ModerationAction {
	REMOVE, RELEASE, RESTORE,
	/** The reports were looked at; the message stays as it is. */
	CLOSE_REPORTS, MUTE, BAN, LIFT, SLOW_MODE_ON, SLOW_MODE_OFF,
	APPEAL_UPHELD,
	/** Only when the decision was over already; otherwise it is a RESTORE or LIFT. */
	APPEAL_REVERSED
}
