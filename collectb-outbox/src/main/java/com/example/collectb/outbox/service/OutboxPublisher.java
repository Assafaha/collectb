package com.example.collectb.outbox.service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.json.JsonMapper;

import com.example.collectb.outbox.model.EventType;
import com.example.collectb.outbox.model.OutboxEvent;

/**
 * Hands unpublished outbox rows to the registered consumers (E-02, decision D-07): in process, at least once.
 *
 * <p>Each event is delivered in one transaction that holds the row's lock ({@code FOR UPDATE SKIP LOCKED}, so several
 * instances share the work without handling an event twice at the same time). For each consumer of the event's type
 * it records a receipt and calls the consumer; when all succeed the row is marked published. When one throws, the whole
 * transaction rolls back, so no consumer's changes for this event stay, and the failure is recorded afterwards: the
 * attempt count goes up and the next attempt moves out by a doubling delay. After the maximum number of attempts the
 * row is parked ({@code dead_at}) and logged at error level. A failed delivery never changes business state.
 */
@Service
public class OutboxPublisher {

	private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

	private static final int MAX_ERROR_LENGTH = 200;
	// keep within outbox_receipt.consumer
	private static final Pattern CONSUMER_NAME = Pattern.compile("[a-z][a-z0-9-]{0,99}");

	private final JdbcClient jdbc;
	private final JsonMapper json;
	private final TransactionTemplate tx;
	private final Map<EventType, List<OutboxConsumer>> consumers = new HashMap<>();
	private final int batchSize;
	private final int maxAttempts;
	private final Duration baseBackoff;
	private final Duration maxBackoff;
	private final Duration retention;

	public OutboxPublisher(JdbcClient jdbc, JsonMapper json, PlatformTransactionManager transactions,
			List<OutboxConsumer> registered,
			@Value("${collectb.outbox.publisher.batch-size:50}") int batchSize,
			@Value("${collectb.outbox.publisher.max-attempts:10}") int maxAttempts,
			@Value("${collectb.outbox.publisher.base-backoff:PT5S}") Duration baseBackoff,
			@Value("${collectb.outbox.publisher.max-backoff:PT15M}") Duration maxBackoff,
			@Value("${collectb.outbox.retention:P30D}") Duration retention) {
		this.jdbc = jdbc;
		this.json = json;
		this.tx = new TransactionTemplate(transactions);
		this.batchSize = batchSize;
		this.maxAttempts = maxAttempts;
		this.baseBackoff = baseBackoff;
		this.maxBackoff = maxBackoff;
		this.retention = retention;
		Set<String> names = new HashSet<>();
		for (OutboxConsumer consumer : registered) {
			if (consumer.name() == null || !CONSUMER_NAME.matcher(consumer.name()).matches()) {
				throw new IllegalStateException("An outbox consumer name is lower case words joined by hyphens, at most 100 characters: "
						+ consumer.getClass().getName());
			}
			if (!names.add(consumer.name())) {
				throw new IllegalStateException("Two outbox consumers are named " + consumer.name());
			}
			for (EventType type : consumer.handles()) {
				consumers.computeIfAbsent(type, key -> new ArrayList<>()).add(consumer);
			}
		}
	}

	/** An event that failed in a consumer; carries what the failure record needs. */
	private static final class DeliveryFailure extends RuntimeException {
		private final UUID eventId;
		private final int attempts;
		private final String consumer;

		DeliveryFailure(UUID eventId, int attempts, String consumer, Throwable cause) {
			super(null, cause, false, false);
			this.eventId = eventId;
			this.attempts = attempts;
			this.consumer = consumer;
		}
	}

	/**
	 * Delivers the events that are due, up to the batch size.
	 *
	 * @return how many were published
	 */
	public int publishDue() {
		if (consumers.isEmpty()) {
			return 0;
		}
		String[] keys = consumers.keySet().stream().map(type -> type.name() + "/" + type.version())
				.toArray(String[]::new);
		int published = 0;
		for (int i = 0; i < batchSize; i++) {
			AtomicReference<OutboxEvent> claimed = new AtomicReference<>();
			try {
				Boolean worked = tx.execute(status -> deliverOne(keys, claimed));
				if (!Boolean.TRUE.equals(worked)) {
					break;
				}
				published++;
			}
			catch (DeliveryFailure failure) {
				recordFailure(failure);
			}
			catch (RuntimeException ex) {
				// a failure outside a consumer (a receipt or the commit): count it too, or the oldest event would be
				// claimed again at every poll and block the rest
				OutboxEvent event = claimed.get();
				if (event == null) {
					throw ex;
				}
				recordFailure(new DeliveryFailure(event.eventId(), event.attempts(), "publisher", ex));
			}
		}
		return published;
	}

	/** @return false when nothing was due */
	private boolean deliverOne(String[] keys, AtomicReference<OutboxEvent> claimedOut) {
		Optional<OutboxEvent> claimed = jdbc.sql("""
				SELECT event_id, event_type, event_version, aggregate_id, correlation_id, payload::text AS payload,
					created_at, attempts
				FROM outbox_event
				WHERE published_at IS NULL AND dead_at IS NULL AND next_attempt_at <= now()
					AND (event_type || '/' || event_version) = ANY (CAST(:keys AS text[]))
				ORDER BY created_at
				LIMIT 1
				FOR UPDATE SKIP LOCKED
				""").param("keys", keys).query((rs, row) -> new OutboxEvent(rs.getObject("event_id", UUID.class),
				new EventType(rs.getString("event_type"), rs.getInt("event_version")),
				rs.getObject("aggregate_id", UUID.class), rs.getObject("correlation_id", UUID.class),
				json.readTree(rs.getString("payload")), rs.getTimestamp("created_at").toInstant(),
				rs.getInt("attempts"))).optional();
		if (claimed.isEmpty()) {
			return false;
		}
		OutboxEvent event = claimed.get();
		claimedOut.set(event);
		for (OutboxConsumer consumer : consumers.get(event.type())) {
			int fresh = jdbc.sql("""
					INSERT INTO outbox_receipt (consumer, event_id) VALUES (:consumer, :event)
					ON CONFLICT DO NOTHING
					""").param("consumer", consumer.name()).param("event", event.eventId()).update();
			if (fresh == 0) {
				continue;
			}
			try {
				consumer.handle(event);
			}
			catch (VirtualMachineError fatal) {
				throw fatal;
			}
			catch (Throwable ex) {
				// an Error from a consumer (a missing class, a failed assertion) counts as a failed attempt too
				throw new DeliveryFailure(event.eventId(), event.attempts(), consumer.name(), ex);
			}
		}
		jdbc.sql("UPDATE outbox_event SET published_at = now() WHERE event_id = :id").param("id", event.eventId())
				.update();
		return true;
	}

	private void recordFailure(DeliveryFailure failure) {
		int attempts = failure.attempts + 1;
		boolean parked = attempts >= maxAttempts;
		Duration delay = backoffAfter(attempts);
		// the class only, here and in the log: a message or stack can hold payment, personal or sealed-pack data
		String error = failure.consumer + ": " + failure.getCause().getClass().getName();
		jdbc.sql("""
				UPDATE outbox_event SET attempts = :attempts, next_attempt_at = now() + make_interval(secs => :delay),
					last_error = :error,
					dead_at = CASE WHEN :parked THEN now() ELSE NULL END
				WHERE event_id = :id AND published_at IS NULL AND attempts = :before
				""").param("attempts", attempts).param("delay", delay.toMillis() / 1000.0)
				.param("error", error.length() > MAX_ERROR_LENGTH ? error.substring(0, MAX_ERROR_LENGTH) : error)
				.param("parked", parked).param("id", failure.eventId).param("before", failure.attempts)
				.update();
		if (parked) {
			log.error("Outbox event parked after {} attempts eventId={} consumer={} error={}", attempts, failure.eventId,
					failure.consumer, failure.getCause().getClass().getName());
		}
		else {
			log.warn("Outbox delivery failed eventId={} consumer={} attempt={} retryIn={} error={}", failure.eventId,
					failure.consumer, attempts, delay, failure.getCause().getClass().getName());
		}
	}

	/** Doubles from the base delay up to the maximum. */
	public Duration backoffAfter(int attempts) {
		long factor = 1L << Math.min(Math.max(attempts - 1, 0), 20);
		Duration delay = baseBackoff.multipliedBy(factor);
		return delay.compareTo(maxBackoff) > 0 ? maxBackoff : delay;
	}

	/** Deletes published events, and the receipts for them, older than the retention. Parked events stay. */
	public int purgePublished() {
		Timestamp before = Timestamp.from(Instant.now().minus(retention));
		int events = jdbc.sql("DELETE FROM outbox_event WHERE published_at < :before").param("before", before)
				.update();
		jdbc.sql("DELETE FROM outbox_receipt WHERE processed_at < :before").param("before", before).update();
		return events;
	}
}
