package com.example.collectb.audit.service;

import java.sql.Types;
import java.util.Objects;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

import com.example.collectb.audit.model.AuditEvent;
import com.example.collectb.audit.model.AuditSource;
import com.example.collectb.audit.model.AuditState;
import com.example.collectb.outbox.model.CorrelationId;

/**
 * Adds to the audit log (E-03). It can only add: there is no way to change or remove an entry here, and the table
 * refuses both.
 *
 * <p>Never pass a password, token, code or secret, nor a name or an e-mail address. A failed login for an unknown
 * account carries nothing of what was typed, because people type passwords into the wrong field.
 */
@Service
public class AuditWriter {

	private final JdbcClient jdbc;
	private final JsonMapper json;
	private final AuditSourceProvider sources;

	public AuditWriter(JdbcClient jdbc, JsonMapper json, AuditSourceProvider sources) {
		this.jdbc = jdbc;
		this.json = json;
		this.sources = sources;
	}

	/**
	 * Records a change in the transaction that makes it, so neither exists without the other.
	 *
	 * @return the id of the entry
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID record(AuditEvent event) {
		return insert(event);
	}

	/**
	 * Records what has no transaction that commits, such as a failed login or a refusal. It stays when the caller's
	 * transaction rolls back. Inside one it needs a second database connection, so call it outside where possible.
	 *
	 * @return the id of the entry
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public UUID recordAlone(AuditEvent event) {
		return insert(event);
	}

	private UUID insert(AuditEvent event) {
		Objects.requireNonNull(event, "event");
		AuditSource source = sources.current();
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO audit_event (audit_event_id, action, outcome, actor_type, actor_id, object_type, object_id,
					brand_id, source_ip, user_agent, correlation_id, state_before, state_after)
				VALUES (:id, :action, :outcome, :actorType, :actorId, :objectType, :objectId, :brand, :ip, :userAgent,
					:correlation, CAST(:before AS jsonb), CAST(:after AS jsonb))
				""").param("id", id).param("action", event.action().name()).param("outcome", event.outcome().name())
				.param("actorType", event.actor().type().name()).param("actorId", event.actor().id())
				.param("objectType", event.objectType()).param("objectId", event.objectId())
				.param("brand", event.brandId(), Types.OTHER).param("ip", source.ip())
				.param("userAgent", source.userAgent()).param("correlation", CorrelationId.currentOrNew())
				.param("before", json(event.before())).param("after", json(event.after())).update();
		return id;
	}

	private String json(AuditState state) {
		return state == null ? null : json.writeValueAsString(state.values());
	}
}
