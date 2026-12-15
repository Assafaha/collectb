package com.example.collectb.blockchain.model;

import java.util.List;
import java.util.Objects;

/** A page of observed events and the opaque cursor to pass back to read what is delivered after it. */
public record ChainEventPage(List<ObservedChainEvent> events, String nextCursor) {

	public ChainEventPage {
		events = List.copyOf(Objects.requireNonNull(events, "events"));
		Objects.requireNonNull(nextCursor, "nextCursor");
		if (nextCursor.length() > 200) {
			throw new IllegalArgumentException("a cursor is at most 200 characters");
		}
	}
}
