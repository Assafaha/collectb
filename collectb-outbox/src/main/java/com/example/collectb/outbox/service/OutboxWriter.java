package com.example.collectb.outbox.service;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

import com.example.collectb.outbox.model.CorrelationId;
import com.example.collectb.outbox.model.EventType;

/**
 * Records an event in the caller's transaction, so it exists exactly when the change it reports does (E-01). Delivery is
 * at least once (E-02), so consumers are idempotent by event id and may not rely on order.
 *
 * <p>Rules for producers:
 * <ul>
 * <li>Append only where the state actually changes, so a replayed command records nothing. Never from an after-commit
 * callback.</li>
 * <li>Keep events thin: ids and states. Consumers load detail through the owning module.</li>
 * <li>Never include secrets (passwords, tokens, keys, salts, seeds, seals), payment data, raw provider payloads or
 * personal data.</li>
 * <li>Never include what a sealed pack holds (PK-04): no template ids, serials, ADC ids, rarities or slots. Use the pack
 * or mint batch id.</li>
 * <li>Give each event type a test that pins its exact set of fields.</li>
 * </ul>
 */
@Service
public class OutboxWriter {

	static final int MAX_PAYLOAD_BYTES = 8 * 1024;

	private final JdbcClient jdbc;
	private final JsonMapper json;

	public OutboxWriter(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	/** @return the event's id */
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID append(EventType type, UUID aggregateId, Record payload) {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(aggregateId, "aggregateId");
		Objects.requireNonNull(payload, "payload");
		String body = json.writeValueAsString(payload);
		if (body.getBytes(StandardCharsets.UTF_8).length > MAX_PAYLOAD_BYTES) {
			// the message carries no payload: it could hold what must not be logged
			throw new IllegalArgumentException("The payload of " + type.name() + " is larger than "
					+ MAX_PAYLOAD_BYTES + " bytes");
		}
		UUID eventId = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO outbox_event (event_id, event_type, event_version, aggregate_id, correlation_id, payload)
				VALUES (:id, :type, :version, :aggregate, :correlation, CAST(:payload AS jsonb))
				""").param("id", eventId).param("type", type.name()).param("version", type.version())
				.param("aggregate", aggregateId).param("correlation", CorrelationId.currentOrNew())
				.param("payload", body).update();
		return eventId;
	}
}
