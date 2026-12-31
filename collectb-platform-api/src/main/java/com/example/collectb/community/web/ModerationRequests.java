package com.example.collectb.community.web;

import com.example.collectb.community.service.ReportReason;

/** What brand and platform moderators send. The person concerned is told the reason, never the note. */
final class ModerationRequests {

	private ModerationRequests() {
	}

	record NoteRequest(String note) {
	}

	record RemoveRequest(ReportReason reason, String note) {
	}

	/** @param hours needed for a mute; a ban without it lasts until it is lifted */
	record RestrictRequest(ReportReason reason, String note, Integer hours) {
	}

	record SlowModeRequest(boolean on) {
	}
}
