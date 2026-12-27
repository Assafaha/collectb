package com.example.collectb.collector.service;

import java.time.Instant;
import java.time.ZoneOffset;

/** The nickname has an allowed form but cannot be taken now. */
public class NicknameRefusedException extends RuntimeException {

	private NicknameRefusedException(String message) {
		super(message);
	}

	/** Taken, held for its last owner or reserved: always the same answer, so none of them can be told apart. */
	static NicknameRefusedException unavailable() {
		return new NicknameRefusedException("That nickname is not available");
	}

	static NicknameRefusedException tooSoon(Instant changeableFrom) {
		return new NicknameRefusedException(
				"You can change your nickname again on " + changeableFrom.atZone(ZoneOffset.UTC).toLocalDate());
	}

	static NicknameRefusedException inactive() {
		return new NicknameRefusedException("Only an active account can choose a nickname");
	}
}
