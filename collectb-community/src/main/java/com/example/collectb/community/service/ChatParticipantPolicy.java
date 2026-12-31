package com.example.collectb.community.service;

import java.util.Optional;
import java.util.UUID;

/** Port to the Collector context: who is asking, and what they may do. Implemented in collectb-platform-api. */
public interface ChatParticipantPolicy {

	enum Age {
		/** No birth date given. */
		UNKNOWN,
		TOO_YOUNG,
		OLD_ENOUGH
	}

	/** @param established whether the account is old enough (24 hours) for its reports to hide a message */
	record Participant(UUID collectorId, boolean active, Age age, boolean hasNickname, boolean established) {
	}

	/** The facts as they are now, never from the token. Empty when the user has no collector profile. */
	Optional<Participant> participant(UUID userId);
}
