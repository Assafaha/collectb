package com.example.collectb.community.service;

/** The restriction, decision or appeal does not exist or is not the caller's; the two are not told apart. */
public class ModerationNotFoundException extends RuntimeException {

	public ModerationNotFoundException() {
		super("Not found");
	}
}
