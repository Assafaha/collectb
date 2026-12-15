package com.example.collectb.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.outbox.model.EventType;
import com.example.collectb.outbox.model.OutboxEvent;
import com.example.collectb.outbox.service.OutboxConsumer;
import com.example.collectb.outbox.service.OutboxPublisher;
import com.example.collectb.outbox.service.OutboxWriter;

/** E-02: at-least-once delivery to idempotent consumers, with retry, parking and purge. */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false", "collectb.outbox.publisher.enabled=false",
		"collectb.outbox.publisher.max-attempts=3", "collectb.outbox.publisher.base-backoff=PT1H",
		"collectb.outbox.publisher.max-backoff=PT2H" })
@Import({ PostgresTestcontainerConfiguration.class, OutboxPublisherIT.Consumers.class })
class OutboxPublisherIT {

	static final EventType TYPE = new EventType("test.publisher-event", 1);
	static final EventType OTHER = new EventType("test.publisher-other", 1);
	static final EventType UNHANDLED = new EventType("test.publisher-unhandled", 1);
	static final String SECRET = "sentinel-secret-4711";

	record Payload(UUID thingId) {
	}

	/** Writes a marker row in its own transaction, so a rollback is visible, then fails when told to. */
	static class Recording implements OutboxConsumer {
		final String name;
		final JdbcTemplate jdbc;
		final List<OutboxEvent> seen = Collections.synchronizedList(new ArrayList<>());
		final AtomicBoolean fail = new AtomicBoolean();

		Recording(String name, JdbcTemplate jdbc) {
			this.name = name;
			this.jdbc = jdbc;
		}

		@Override
		public String name() {
			return name;
		}

		@Override
		public Set<EventType> handles() {
			return Set.of(TYPE);
		}

		@Override
		public void handle(OutboxEvent event) {
			seen.add(event);
			jdbc.update("INSERT INTO platform_user (user_id, email, display_name) VALUES (?, ?, 'Marker')",
					UUID.randomUUID(), name + "-" + event.eventId() + "@example.test");
			if (fail.get()) {
				throw new IllegalStateException(SECRET);
			}
		}
	}

	@TestConfiguration
	static class Consumers {
		@Bean
		Recording alpha(JdbcTemplate jdbc) {
			return new Recording("test-alpha", jdbc);
		}

		@Bean
		OutboxConsumer gamma(TransactionTemplate tx) {
			return new OutboxConsumer() {
				@Override
				public String name() {
					return "test-gamma";
				}

				@Override
				public Set<EventType> handles() {
					return Set.of(OTHER);
				}

				@Override
				public void handle(OutboxEvent event) {
					// swallows a failure of a joined transaction: the commit then fails, outside the consumer
					try {
						tx.executeWithoutResult(status -> {
							throw new IllegalStateException(SECRET);
						});
					}
					catch (IllegalStateException ignored) {
						// deliberately swallowed
					}
				}
			};
		}

		@Bean
		Recording beta(JdbcTemplate jdbc) {
			return new Recording("test-beta", jdbc);
		}
	}

	@Autowired
	private OutboxPublisher publisher;
	@Autowired
	private OutboxWriter outbox;
	@Autowired
	private TransactionTemplate tx;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private Recording alpha;
	@Autowired
	private Recording beta;

	private final UUID thingId = UUID.randomUUID();

	@BeforeEach
	void reset() {
		cleanUp();
		alpha.seen.clear();
		beta.seen.clear();
		alpha.fail.set(false);
		beta.fail.set(false);
	}

	@AfterEach
	void cleanUp() {
		jdbc.update("DELETE FROM outbox_receipt WHERE consumer LIKE 'test-%'");
		jdbc.update("DELETE FROM outbox_event WHERE event_type LIKE 'test.publisher-%'");
		jdbc.update("DELETE FROM platform_user WHERE display_name = 'Marker'");
	}

	private UUID append(EventType type) {
		return tx.execute(status -> outbox.append(type, thingId, new Payload(thingId)));
	}

	private int markers() {
		return jdbc.queryForObject("SELECT count(*) FROM platform_user WHERE display_name = 'Marker'", Integer.class);
	}

	private void makeDue(UUID eventId) {
		jdbc.update("UPDATE outbox_event SET next_attempt_at = now() - interval '1 second' WHERE event_id = ?",
				eventId);
	}

	@Test
	void deliversToEveryConsumerOfTheTypeAndMarksPublished() {
		UUID id = append(TYPE);

		assertThat(publisher.publishDue()).isEqualTo(1);

		assertThat(alpha.seen).hasSize(1);
		assertThat(beta.seen).hasSize(1);
		OutboxEvent event = alpha.seen.get(0);
		assertThat(event.eventId()).isEqualTo(id);
		assertThat(event.type()).isEqualTo(TYPE);
		assertThat(event.aggregateId()).isEqualTo(thingId);
		assertThat(event.payload().get("thingId").asString()).isEqualTo(thingId.toString());
		assertThat(jdbc.queryForObject("SELECT published_at IS NOT NULL FROM outbox_event WHERE event_id = ?",
				Boolean.class, id)).isTrue();
		assertThat(publisher.publishDue()).isZero();
	}

	@Test
	void aRepeatedDeliveryHasNoSecondEffect() {
		UUID id = append(TYPE);
		publisher.publishDue();
		assertThat(markers()).isEqualTo(2);

		// as after a crash between the consumers' commit and the published mark, or a manual replay
		jdbc.update("UPDATE outbox_event SET published_at = NULL WHERE event_id = ?", id);
		assertThat(publisher.publishDue()).isEqualTo(1);

		assertThat(alpha.seen).hasSize(1);
		assertThat(beta.seen).hasSize(1);
		assertThat(markers()).isEqualTo(2);
	}

	@Test
	void aFailureLeavesTheRowUnpublishedAndRollsBackEveryConsumersChanges() {
		UUID id = append(TYPE);
		beta.fail.set(true);

		assertThat(publisher.publishDue()).isZero();

		var row = jdbc.queryForMap("SELECT published_at, attempts, last_error, dead_at, "
				+ "next_attempt_at > now() + interval '30 minutes' AS later FROM outbox_event WHERE event_id = ?", id);
		assertThat(row.get("published_at")).isNull();
		assertThat(row.get("attempts")).isEqualTo(1);
		assertThat(row.get("dead_at")).isNull();
		assertThat(row.get("later")).isEqualTo(true);
		// the class only: the message could hold what must not be stored
		assertThat((String) row.get("last_error")).isEqualTo("test-beta: java.lang.IllegalStateException");
		assertThat(markers()).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_receipt WHERE event_id = ?", Integer.class, id))
				.isZero();
		// not due again yet
		assertThat(publisher.publishDue()).isZero();
		assertThat(beta.seen).hasSize(1);
	}

	@Test
	void aLaterAttemptDeliversOnceToEachConsumerAfterTheFailureClears() {
		UUID id = append(TYPE);
		beta.fail.set(true);
		publisher.publishDue();

		beta.fail.set(false);
		makeDue(id);
		assertThat(publisher.publishDue()).isEqualTo(1);

		assertThat(markers()).isEqualTo(2);
		assertThat(jdbc.queryForObject("SELECT published_at IS NOT NULL FROM outbox_event WHERE event_id = ?",
				Boolean.class, id)).isTrue();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_receipt WHERE event_id = ?", Integer.class, id))
				.isEqualTo(2);
	}

	@Test
	void anEventIsParkedAfterTheMaximumAttemptsAndNotRetried() {
		UUID id = append(TYPE);
		alpha.fail.set(true);

		for (int i = 0; i < 3; i++) {
			publisher.publishDue();
			makeDue(id);
		}

		var row = jdbc.queryForMap("SELECT attempts, dead_at, published_at FROM outbox_event WHERE event_id = ?", id);
		assertThat(row.get("attempts")).isEqualTo(3);
		assertThat(row.get("dead_at")).isNotNull();
		assertThat(row.get("published_at")).isNull();
		int calls = alpha.seen.size();
		assertThat(publisher.publishDue()).isZero();
		assertThat(alpha.seen).hasSize(calls);
	}

	@Test
	void aTypeNoConsumerHandlesIsLeftUntouched() {
		UUID id = append(UNHANDLED);

		assertThat(publisher.publishDue()).isZero();

		var row = jdbc.queryForMap("SELECT published_at, attempts FROM outbox_event WHERE event_id = ?", id);
		assertThat(row.get("published_at")).isNull();
		assertThat(row.get("attempts")).isEqualTo(0);
	}

	@Test
	void theBackoffDoublesAndStopsAtTheMaximum() {
		assertThat(publisher.backoffAfter(1)).hasHours(1);
		assertThat(publisher.backoffAfter(2)).hasHours(2);
		assertThat(publisher.backoffAfter(9)).hasHours(2);
	}

	@Test
	void purgeRemovesOldPublishedEventsAndTheirReceiptsOnly() {
		UUID old = append(TYPE);
		publisher.publishDue();
		jdbc.update("UPDATE outbox_event SET published_at = now() - interval '31 days' WHERE event_id = ?", old);
		jdbc.update("UPDATE outbox_receipt SET processed_at = now() - interval '31 days' WHERE event_id = ?", old);
		UUID fresh = append(TYPE);
		publisher.publishDue();
		UUID waiting = append(UNHANDLED);
		UUID parked = append(TYPE);
		jdbc.update("UPDATE outbox_event SET dead_at = now() - interval '40 days' WHERE event_id = ?", parked);

		publisher.purgePublished();

		assertThat(exists(old)).isFalse();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_receipt WHERE event_id = ?", Integer.class, old))
				.isZero();
		assertThat(exists(fresh)).isTrue();
		assertThat(exists(waiting)).isTrue();
		assertThat(exists(parked)).isTrue();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_receipt WHERE event_id = ?", Integer.class,
				fresh)).isEqualTo(2);
	}

	@Test
	void aFailureOutsideAConsumerIsCountedAndDoesNotBlockLaterEvents() {
		UUID broken = append(OTHER);
		UUID later = append(TYPE);

		assertThat(publisher.publishDue()).isEqualTo(1);

		var row = jdbc.queryForMap("SELECT published_at, attempts, last_error FROM outbox_event WHERE event_id = ?",
				broken);
		assertThat(row.get("published_at")).isNull();
		assertThat(row.get("attempts")).isEqualTo(1);
		assertThat((String) row.get("last_error")).startsWith("publisher: ").doesNotContain(SECRET);
		assertThat(jdbc.queryForObject("SELECT published_at IS NOT NULL FROM outbox_event WHERE event_id = ?",
				Boolean.class, later)).isTrue();
	}

	@Test
	void theLogNamesTheExceptionClassButNeverItsMessageOrStack() {
		Logger logger = (Logger) LoggerFactory.getLogger(OutboxPublisher.class);
		ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try {
			append(TYPE);
			alpha.fail.set(true);
			publisher.publishDue();
		}
		finally {
			logger.detachAppender(appender);
		}

		assertThat(appender.list).isNotEmpty();
		for (ILoggingEvent line : appender.list) {
			assertThat(line.getFormattedMessage()).doesNotContain(SECRET);
			assertThat(line.getThrowableProxy()).isNull();
		}
		assertThat(appender.list.get(0).getFormattedMessage()).contains("java.lang.IllegalStateException");
	}

	@Test
	void aConsumerNameThatCannotBeAReceiptKeyIsRefusedAtStartup() {
		OutboxConsumer bad = new OutboxConsumer() {
			@Override
			public String name() {
				return "x".repeat(101);
			}

			@Override
			public Set<EventType> handles() {
				return Set.of(TYPE);
			}

			@Override
			public void handle(OutboxEvent event) {
			}
		};

		assertThatThrownBy(() -> new OutboxPublisher(null, null, null, List.of(bad), 1, 1, Duration.ZERO, Duration.ZERO,
				Duration.ZERO)).isInstanceOf(IllegalStateException.class);
	}

	private boolean exists(UUID id) {
		return jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE event_id = ?", Integer.class, id) == 1;
	}
}
