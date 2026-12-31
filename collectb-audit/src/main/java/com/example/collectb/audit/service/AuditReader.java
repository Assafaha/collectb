package com.example.collectb.audit.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import com.example.collectb.audit.model.AuditAction;
import com.example.collectb.audit.model.AuditEntry;

/**
 * Reads the audit log (E-05). It does not decide who may read: the caller checks that, and records that it was read.
 */
@Service
public class AuditReader {

	private static final TypeReference<Map<String, List<String>>> STATE = new TypeReference<>() {
	};

	/** What to look for; null means any. {@code from} is included, {@code to} is not. */
	public record Filter(String actorId, String objectType, String objectId, AuditAction action, Instant from,
			Instant to) {
	}

	/** Where a page ended. Reading adds entries itself, so pages follow an entry and not a number. */
	public record Position(Instant occurredAt, UUID id) {
	}

	/** Newest first. {@code next} is null on the last page. */
	public record Page(List<AuditEntry> items, Position next) {
	}

	private final JdbcClient jdbc;
	private final JsonMapper json;

	public AuditReader(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	@Transactional(readOnly = true)
	public Page find(Filter filter, Position after, int size) {
		List<String> where = new ArrayList<>(List.of("true"));
		Map<String, Object> params = new HashMap<>();
		add(where, params, "actor_id = :actorId", "actorId", filter.actorId());
		add(where, params, "object_type = :objectType", "objectType", filter.objectType());
		add(where, params, "object_id = :objectId", "objectId", filter.objectId());
		add(where, params, "action = :action", "action", filter.action() == null ? null : filter.action().name());
		add(where, params, "occurred_at >= :from", "from", time(filter.from()));
		add(where, params, "occurred_at < :to", "to", time(filter.to()));
		if (after != null) {
			where.add("(occurred_at, audit_event_id) < (:afterTime, :afterId)");
			params.put("afterTime", time(after.occurredAt()));
			params.put("afterId", after.id());
		}
		params.put("limit", size + 1); // one more tells whether there is a next page
		List<AuditEntry> found = jdbc.sql("SELECT * FROM audit_event WHERE " + String.join(" AND ", where)
				+ " ORDER BY occurred_at DESC, audit_event_id DESC LIMIT :limit").params(params).query(this::entry)
				.list();
		if (found.size() <= size) {
			return new Page(found, null);
		}
		AuditEntry last = found.get(size - 1);
		return new Page(found.subList(0, size), new Position(last.occurredAt(), last.id()));
	}

	@Transactional(readOnly = true)
	public Optional<AuditEntry> get(UUID id) {
		return jdbc.sql("SELECT * FROM audit_event WHERE audit_event_id = :id").param("id", id).query(this::entry)
				.optional();
	}

	private static void add(List<String> where, Map<String, Object> params, String condition, String name,
			Object value) {
		if (value != null) {
			where.add(condition);
			params.put(name, value);
		}
	}

	private static OffsetDateTime time(Instant instant) {
		return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
	}

	private AuditEntry entry(ResultSet row, int number) throws SQLException {
		return new AuditEntry(row.getObject("audit_event_id", UUID.class),
				row.getObject("occurred_at", OffsetDateTime.class).toInstant(), row.getString("action"),
				row.getString("outcome"), row.getString("actor_type"), row.getString("actor_id"),
				row.getString("object_type"), row.getString("object_id"), row.getObject("brand_id", UUID.class),
				row.getString("source_ip"), row.getString("user_agent"), row.getObject("correlation_id", UUID.class),
				state(row.getString("state_before")), state(row.getString("state_after")));
	}

	private Map<String, List<String>> state(String value) {
		return value == null ? null : json.readValue(value, STATE);
	}
}
