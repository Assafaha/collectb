package com.example.collectb.packmint;

import java.util.Set;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.example.collectb.adc.service.PackMintService;
import com.example.collectb.outbox.model.EventType;
import com.example.collectb.outbox.model.OutboxEvent;
import com.example.collectb.outbox.service.OutboxConsumer;

/**
 * Turns {@code pack.mint-requested} into a stored mint attempt (PK-34) and does nothing else: no custody or chain call,
 * so the event cannot be lost to a provider outage; the orchestrator drives the attempt. The pack is taken from the
 * event's aggregate, never trusted for authorization: the service only starts an attempt for a pack that is sealed.
 * A repeated event, or one for a pack that was voided meanwhile, changes nothing.
 */
@Component
@ConditionalOnProperty(name = "collectb.pack-mint.enabled", havingValue = "true")
class PackMintRequestedConsumer implements OutboxConsumer {

	private static final EventType MINT_REQUESTED = new EventType("pack.mint-requested", 1);

	private final PackMintService mints;

	PackMintRequestedConsumer(PackMintService mints) {
		this.mints = mints;
	}

	@Override
	public String name() {
		return "pack-mint";
	}

	@Override
	public Set<EventType> handles() {
		return Set.of(MINT_REQUESTED);
	}

	@Override
	public void handle(OutboxEvent event) {
		UUID packId = event.aggregateId();
		mints.request(packId);
	}
}
