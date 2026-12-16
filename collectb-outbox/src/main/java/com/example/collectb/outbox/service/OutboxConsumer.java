package com.example.collectb.outbox.service;

import java.util.Set;

import com.example.collectb.outbox.model.EventType;
import com.example.collectb.outbox.model.OutboxEvent;

/**
 * Reacts to events from the outbox. A Spring bean implementing this is found by the publisher; there is no other
 * registration.
 *
 * <p>Delivery is at least once and not ordered across aggregates. The publisher records a receipt for (consumer, event
 * id) in the same transaction as {@link #handle}, so an event that was handled once is not handed to this consumer
 * again, and the consumer's own database changes commit with the receipt or not at all. Anything else the consumer
 * does (a provider call, a message) can be repeated after a crash, so it must be idempotent by event id itself.
 * Throwing leaves the event unpublished and retries it later with a growing delay; after the maximum number of attempts
 * the event is parked for an operator. An event whose type and version no consumer lists stays untouched until one
 * does.
 *
 * <p>A consumer runs on the scheduler thread with no user, as a system actor. It re-derives scope and ownership from its
 * own module by aggregate id and never trusts a payload field for authorization. It must not log or store the payload
 * or an exception message from its collaborators.
 */
public interface OutboxConsumer {

	/** Stable and unique; it keys the receipts, so renaming a consumer makes it receive old events again. */
	String name();

	/** The event types and versions this consumer handles. A new version is a new entry; keep the old one meanwhile. */
	Set<EventType> handles();

	/** Runs inside a transaction that also records the receipt. */
	void handle(OutboxEvent event);
}
