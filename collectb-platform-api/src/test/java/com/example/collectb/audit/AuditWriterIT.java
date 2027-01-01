package com.example.collectb.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.example.collectb.OwnerJdbc;
import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.audit.model.AuditAction;
import com.example.collectb.audit.model.AuditActor;
import com.example.collectb.audit.model.AuditEvent;
import com.example.collectb.audit.model.AuditOutcome;
import com.example.collectb.audit.model.AuditState;
import com.example.collectb.audit.service.AuditWriter;
import com.example.collectb.outbox.model.CorrelationId;

/** E-03: an entry is written with the change it records, and nothing changes it afterwards. */
@SpringBootTest(properties = "collectb.commerce.hold.sweep-enabled=false")
@Import(PostgresTestcontainerConfiguration.class)
class AuditWriterIT {

	@Autowired
	private AuditWriter audit;
	@Autowired
	private TransactionTemplate tx;
	@Autowired
	private JdbcTemplate jdbc;

	private final UUID actorId = UUID.randomUUID();
	private final UUID userId = UUID.randomUUID();
	private final UUID brandId = UUID.randomUUID();

	@AfterEach
	void cleanUp() {
		MDC.remove(CorrelationId.MDC_KEY);
		RequestContextHolder.resetRequestAttributes();
	}

	private AuditEvent event() {
		return AuditEvent.of(AuditAction.ROLE_ASSIGNED, AuditOutcome.SUCCESS, AuditActor.user(actorId))
				.on("USER", userId).inBrand(brandId)
				.changed(null, AuditState.of("role", "BRAND_EDITOR").and("scopes", List.of("b", "a")));
	}

	private int entries() {
		return jdbc.queryForObject("SELECT count(*) FROM audit_event WHERE object_id = ?", Integer.class,
				userId.toString());
	}

	@Test
	void anEntryHoldsWhoWhatWhereAndWhen() {
		UUID correlation = UUID.randomUUID();
		MDC.put(CorrelationId.MDC_KEY, correlation.toString());
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr("192.0.2.7");
		request.addHeader("User-Agent", "Test/1.0");
		RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

		UUID id = tx.execute(status -> audit.record(event()));

		Map<String, Object> entry = jdbc.queryForMap("""
				SELECT *, state_after::text AS after_text, occurred_at > now() - interval '1 minute' AS recent
				FROM audit_event WHERE audit_event_id = ?
				""", id);
		assertThat(entry).containsEntry("action", "ROLE_ASSIGNED").containsEntry("outcome", "SUCCESS")
				.containsEntry("actor_type", "USER").containsEntry("actor_id", actorId.toString())
				.containsEntry("object_type", "USER").containsEntry("object_id", userId.toString())
				.containsEntry("brand_id", brandId).containsEntry("source_ip", "192.0.2.7")
				.containsEntry("user_agent", "Test/1.0").containsEntry("correlation_id", correlation)
				.containsEntry("state_before", null).containsEntry("recent", true)
				.containsEntry("after_text", "{\"role\": [\"BRAND_EDITOR\"], \"scopes\": [\"a\", \"b\"]}");
	}

	@Test
	void aRolledBackChangeLeavesNoEntry() {
		tx.executeWithoutResult(status -> {
			audit.record(event());
			status.setRollbackOnly();
		});

		assertThat(entries()).isZero();
	}

	@Test
	void aChangeIsNotRecordedOutsideItsTransaction() {
		assertThatThrownBy(() -> audit.record(event())).isInstanceOf(IllegalTransactionStateException.class);
		assertThat(entries()).isZero();
	}

	@Test
	void aRefusalStaysWhenTheCallerRollsBack() {
		tx.executeWithoutResult(status -> {
			audit.recordAlone(AuditEvent.of(AuditAction.ACCESS_DENIED, AuditOutcome.DENIED, AuditActor.user(actorId))
					.on("USER", userId));
			status.setRollbackOnly();
		});

		assertThat(entries()).isEqualTo(1);
	}

	@Test
	void somebodyUnknownIsRecordedWithoutAnObjectOrBrand() {
		RequestContextHolder.resetRequestAttributes(); // the test framework sets a request of its own
		UUID id = audit.recordAlone(
				AuditEvent.of(AuditAction.LOGIN_FAILED, AuditOutcome.FAILURE, AuditActor.unknown()));

		assertThat(jdbc.queryForMap("SELECT * FROM audit_event WHERE audit_event_id = ?", id))
				.containsEntry("actor_type", "UNKNOWN").containsEntry("actor_id", null)
				.containsEntry("object_type", null).containsEntry("brand_id", null).containsEntry("source_ip", null);
	}

	@Test
	void theTableRefusesEveryChange() {
		UUID id = audit.recordAlone(event());

		assertThatThrownBy(() -> jdbc.update("UPDATE audit_event SET outcome = 'FAILURE' WHERE audit_event_id = ?", id))
				.isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("written once");
		assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_event WHERE audit_event_id = ?", id))
				.isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("written once");
		assertThatThrownBy(() -> OwnerJdbc.of(jdbc).execute("TRUNCATE audit_event"))
				.isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("written once");
		assertThat(entries()).isEqualTo(1);
	}
}
