package com.example.collectb.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.outbox.model.CorrelationId;
import com.example.collectb.outbox.model.EventType;
import com.example.collectb.outbox.service.OutboxWriter;

/** E-01: an event is stored exactly when the change it reports is. */
@SpringBootTest(properties = "collectb.commerce.hold.sweep-enabled=false")
@Import(PostgresTestcontainerConfiguration.class)
class OutboxWriterIT {

	private static final EventType TYPE = new EventType("test.thing-happened", 3);

	record Payload(UUID thingId, String state) {
	}

	@Autowired
	private OutboxWriter outbox;
	@Autowired
	private TransactionTemplate tx;
	@Autowired
	private JdbcTemplate jdbc;
	@PersistenceContext
	private EntityManager em;

	private final UUID thingId = UUID.randomUUID();

	@AfterEach
	void cleanUp() {
		MDC.remove(CorrelationId.MDC_KEY);
		jdbc.update("DELETE FROM outbox_event WHERE aggregate_id = ?", thingId);
		jdbc.update("DELETE FROM platform_user WHERE user_id = ?", thingId);
	}

	/** A domain change through JPA's connection, to show both writes share the transaction. */
	private void change() {
		em.createNativeQuery("INSERT INTO platform_user (user_id, email, display_name) VALUES (:i, :e, 'Outbox')")
				.setParameter("i", thingId).setParameter("e", "outbox-" + thingId + "@example.test").executeUpdate();
	}

	private int changes() {
		return jdbc.queryForObject("SELECT count(*) FROM platform_user WHERE user_id = ?", Integer.class, thingId);
	}

	private int events() {
		return jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id = ?", Integer.class, thingId);
	}

	private Map<String, Object> stored() {
		return jdbc.queryForMap("""
				SELECT event_id, event_type, event_version, correlation_id, payload::text AS payload, published_at,
					attempts, created_at FROM outbox_event WHERE aggregate_id = ?
				""", thingId);
	}

	@Test
	void theEventIsStoredWithTheChange() {
		UUID correlation = UUID.randomUUID();
		MDC.put(CorrelationId.MDC_KEY, correlation.toString());

		UUID eventId = tx.execute(status -> {
			change();
			return outbox.append(TYPE, thingId, new Payload(thingId, "DONE"));
		});

		assertThat(changes()).isEqualTo(1);
		Map<String, Object> event = stored();
		assertThat(event).containsEntry("event_id", eventId).containsEntry("event_type", "test.thing-happened")
				.containsEntry("event_version", 3).containsEntry("correlation_id", correlation)
				.containsEntry("published_at", null).containsEntry("attempts", 0);
		assertThat((String) event.get("payload")).contains(thingId.toString(), "\"state\"", "DONE");
		assertThat(event.get("created_at")).isNotNull();
	}

	@Test
	void aRolledBackChangeLeavesNoEvent() {
		assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
			change();
			outbox.append(TYPE, thingId, new Payload(thingId, "DONE"));
			throw new IllegalStateException("the change fails after the event");
		})).hasMessageContaining("after the event");

		assertThat(changes()).isZero();
		assertThat(events()).isZero();
	}

	@Test
	void anEventThatCannotBeStoredTakesTheChangeWithIt() {
		assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
			change();
			outbox.append(TYPE, thingId, new Payload(thingId, "x".repeat(9000)));
		})).isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("xxx");

		assertThat(changes()).isZero();
		assertThat(events()).isZero();
	}

	@Test
	void anEventNeedsATransaction() {
		assertThatThrownBy(() -> outbox.append(TYPE, thingId, new Payload(thingId, "DONE")))
				.isInstanceOf(IllegalTransactionStateException.class);
		assertThat(events()).isZero();
	}

	@Test
	void anEventGetsACorrelationIdEvenOutsideARequest() {
		tx.executeWithoutResult(status -> outbox.append(TYPE, thingId, new Payload(thingId, "DONE")));

		assertThat(stored().get("correlation_id")).isNotNull();
		assertThat(MDC.get(CorrelationId.MDC_KEY)).isNull();
	}

	@Test
	void theTableRefusesUnversionedOrBadlyNamedEventsAndPayloadsThatAreNotObjects() {
		for (Object[] bad : new Object[][] { { "Bad Name", 1, "{}" }, { "test.thing", 0, "{}" },
				{ "test.thing", 1, "[]" } }) {
			assertThatThrownBy(() -> jdbc.update("""
					INSERT INTO outbox_event (event_id, event_type, event_version, aggregate_id, correlation_id, payload)
					VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb))
					""", UUID.randomUUID(), bad[0], bad[1], thingId, UUID.randomUUID(), bad[2]))
					.isInstanceOf(DataIntegrityViolationException.class);
		}
	}
}
