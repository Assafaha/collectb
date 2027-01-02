package com.example.collectb.community.service;

/** A message, or the acceptance of the rules, was refused. The reason is for the person who sent it. */
public class ChatRefusedException extends RuntimeException {

	public enum Reason {
		/** What the collector or the room is missing. */
		ROOM_READ_ONLY, MUTED, BIRTH_DATE_MISSING, NICKNAME_MISSING, RULES_NOT_ACCEPTED,
		/** What is wrong with the text. */
		EMPTY, TOO_LONG, BAD_CHARACTERS, CONTACT_DETAILS, BLOCKED_WORD,
		/** Three seconds between messages, twenty in five minutes, thirty seconds in slow mode. */
		TOO_FAST, TOO_MANY, SLOW_MODE,
		/** The client's message id was used for another text. */
		ID_REUSED,
		/** The accepted rules are not the current ones. */
		RULES_CHANGED
	}

	private final Reason reason;

	public ChatRefusedException(Reason reason) {
		super(reason.name());
		this.reason = reason;
	}

	public Reason getReason() {
		return reason;
	}
}
