package com.example.collectb.community.service;

/** The caller may not take part in the community at all. */
public class ChatAccessDeniedException extends RuntimeException {

	public enum Reason {
		NOT_A_COLLECTOR, ACCOUNT_NOT_ACTIVE, TOO_YOUNG, BANNED
	}

	private final Reason reason;

	public ChatAccessDeniedException(Reason reason) {
		super(reason.name());
		this.reason = reason;
	}

	public Reason getReason() {
		return reason;
	}
}
