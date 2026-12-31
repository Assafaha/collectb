package com.example.collectb.community.service;

/** A moderator's step, or an appeal, that cannot be done. The reason is for whoever tried. */
public class ModerationRefusedException extends RuntimeException {

	public enum Reason {
		/** What is wrong with the request. */
		REASON_MISSING, BAD_TEXT, BAD_DURATION,
		/** Somebody was first, or there is nothing left to decide. */
		ALREADY_DECIDED,
		/** Reports hid the message: it has to be released or removed. */
		HIDDEN,
		/** The platform has undone this once; the brand cannot do it again. */
		OVERRULED,
		/** The platform has still to answer an appeal about the same message. */
		APPEAL_OPEN,
		ALREADY_RESTRICTED,
		/** The account of whoever wrote it is gone. */
		NO_AUTHOR,
		ALREADY_APPEALED,
		/** Undone or run out already, so there is nothing to appeal against. */
		NOT_IN_FORCE,
		/** Needs a second factor given just now. */
		STEP_UP_REQUIRED
	}

	private final Reason reason;

	public ModerationRefusedException(Reason reason) {
		super(reason.name());
		this.reason = reason;
	}

	public Reason getReason() {
		return reason;
	}
}
