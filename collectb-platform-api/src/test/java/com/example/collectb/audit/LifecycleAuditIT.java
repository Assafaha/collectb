package com.example.collectb.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.audit.service.AuditWriter;
import com.example.collectb.catalog.service.TemplateApprovalHook;

/** The brand and template decisions in the audit log (E-10). */
@SpringBootTest(properties = "collectb.catalog.allow-development-mfa-bypass=false")
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class LifecycleAuditIT {

	@Autowired
	private MockMvc mvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private TransactionTemplate transactions;
	@MockitoSpyBean
	private AuditWriter audit;
	@MockitoSpyBean
	private TemplateApprovalHook approvalHook;

	private UUID author;
	private UUID decider;
	private UUID brand;
	private UUID collection;
	private UUID template;

	@BeforeEach
	void aTemplateWaitingForReview() {
		List<UUID> users = jdbc.queryForList("SELECT user_id FROM platform_user ORDER BY email LIMIT 2", UUID.class);
		author = users.get(0);
		decider = users.get(1);
		String code = "audit-" + UUID.randomUUID();
		brand = jdbc.queryForObject("""
				INSERT INTO brand (brand_code, name, license_status, created_by_user_id) VALUES (?, ?, 'ACTIVE', ?)
				RETURNING brand_id""", UUID.class, code, code, author);
		collection = jdbc.queryForObject("""
				INSERT INTO collection (brand_id, collection_code, name, release_status, created_by_user_id)
				VALUES (?, 'C', 'Collection', 'APPROVED', ?) RETURNING collection_id""", UUID.class, brand, author);
		template = jdbc.queryForObject("""
				INSERT INTO collectible_template (collection_id, template_code, display_name, edition_size,
					publish_status, created_by_user_id)
				VALUES (?, 'T', 'Secret name', 3, 'READY_FOR_REVIEW', ?) RETURNING template_id""", UUID.class,
				collection, author);
	}

	@Test
	void eachTemplateDecisionIsRecordedWithTheBrandAndBothStates() throws Exception {
		assertThat(decide("review", "{\"decision\":\"APPROVE\",\"comment\":\"free text\"}")).isEqualTo(200);
		assertThat(decide("publish", null)).isEqualTo(200);
		assertThat(decide("retire", null)).isEqualTo(200);

		List<Map<String, Object>> rows = entries();
		assertThat(rows).extracting(row -> row.get("action") + " " + row.get("before") + ">" + row.get("after"))
				.containsExactly("TEMPLATE_APPROVED READY_FOR_REVIEW>APPROVED", "TEMPLATE_PUBLISHED APPROVED>PUBLISHED",
						"TEMPLATE_RETIRED PUBLISHED>RETIRED");
		assertThat(rows).allSatisfy(row -> {
			assertThat(row).containsEntry("actor_id", decider.toString()).containsEntry("object_type", "TEMPLATE")
					.containsEntry("object_id", template.toString()).containsEntry("outcome", "SUCCESS");
			assertThat(row.get("whole").toString()).doesNotContain("Secret name", "free text");
		});
	}

	@Test
	void askingForChangesIsNoneOfTheRecordedDecisions() throws Exception {
		assertThat(decide("review", "{\"decision\":\"REQUEST_CHANGES\",\"comment\":\"again\"}")).isEqualTo(200);
		assertThat(entries()).isEmpty();
	}

	@Test
	void aBrandStatusIsRecordedOnlyWhenItChanges() throws Exception {
		assertThat(brandStatus("ACTIVE")).isEqualTo(200);
		assertThat(entries()).isEmpty();
		assertThat(brandStatus("SUSPENDED")).isEqualTo(200);
		assertThat(entries()).singleElement().satisfies(row -> assertThat(row)
				.containsEntry("action", "BRAND_STATUS_CHANGED").containsEntry("before", "ACTIVE")
				.containsEntry("after", "SUSPENDED").containsEntry("actor_id", decider.toString())
				.containsEntry("object_type", "BRAND").containsEntry("object_id", brand.toString()));
	}

	@Test
	void aDecisionThatIsRolledBackLeavesNoEntry() {
		doThrow(new IllegalArgumentException("no serials")).when(approvalHook).onTemplateApproved(any(), anyInt());
		assertThat(status(() -> decide("review", "{\"decision\":\"APPROVE\",\"comment\":null}"))).isEqualTo(400);
		assertThat(templateStatus()).isEqualTo("READY_FOR_REVIEW");
		assertThat(entries()).isEmpty();
	}

	@Test
	void withoutAnEntryThereIsNoDecision() {
		// the writer itself, behind the check that a transaction is open
		AuditWriter writer = AopTestUtils.getUltimateTargetObject(audit);
		doThrow(new IllegalArgumentException("the log is down")).when(writer).record(any());
		assertThat(status(() -> decide("review", "{\"decision\":\"APPROVE\",\"comment\":null}"))).isEqualTo(400);
		assertThat(templateStatus()).isEqualTo("READY_FOR_REVIEW");
		assertThat(status(() -> brandStatus("SUSPENDED"))).isEqualTo(400);
		assertThat(jdbc.queryForObject("SELECT license_status FROM brand WHERE brand_id = ?", String.class, brand))
				.isEqualTo("ACTIVE");
	}

	/** Each decision starts while a change that rules it out is being saved: it must wait, and then be refused. */
	@ParameterizedTest
	@CsvSource({ "READY_FOR_REVIEW, DRAFT, review", "APPROVED, RETIRED, publish", "PUBLISHED, RETIRED, retire",
			"READY_FOR_REVIEW, APPROVED, withdraw-from-review", "DRAFT, READY_FOR_REVIEW, submit-for-review" })
	void aDecisionSeesTheChangeSavedJustBeforeIt(String start, String other, String action) throws Exception {
		jdbc.update("UPDATE collectible_template SET publish_status = ? WHERE template_id = ?", start, template);
		int answer = during("UPDATE collectible_template SET publish_status = '" + other + "' WHERE template_id = ?",
				template, () -> decide(action, "review".equals(action) ? "{\"decision\":\"APPROVE\",\"comment\":null}" : null));
		assertThat(answer).isEqualTo(409);
		assertThat(templateStatus()).isEqualTo(other);
		assertThat(entries()).isEmpty();
	}

	@Test
	void aBrandChangeRecordsTheStatusSavedJustBeforeIt() throws Exception {
		int answer = during("UPDATE brand SET license_status = 'TERMINATED' WHERE brand_id = ?", brand,
				() -> brandStatus("SUSPENDED"));
		assertThat(answer).isEqualTo(200);
		assertThat(entries()).singleElement().satisfies(row -> assertThat(row).containsEntry("before", "TERMINATED")
				.containsEntry("after", "SUSPENDED"));
	}

	/** Makes the call while the update is not committed yet, and commits it once the call waits for it. */
	private int during(String update, UUID id, Call call) throws Exception {
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<Integer> answer = transactions.execute(open -> {
				jdbc.update(update, id);
				Integer pid = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
				Future<Integer> running = executor.submit(call::run);
				await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.queryForObject("""
						SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))""", Integer.class,
						pid) > 0);
				return running;
			});
			return answer.get(20, TimeUnit.SECONDS);
		}
	}

	private interface Call {
		int run() throws Exception;
	}

	private static int status(Call call) {
		try {
			return call.run();
		}
		catch (Exception ex) {
			throw new AssertionError(ex);
		}
	}

	private int decide(String action, String body) throws Exception {
		return send(post("/api/v1/brands/{b}/collections/{c}/templates/{t}/" + action, brand, collection, template),
				body, "TEMPLATE:APPROVE", "TEMPLATE:PUBLISH", "TEMPLATE:RETIRE", "TEMPLATE:WITHDRAW_FROM_REVIEW",
				"TEMPLATE:SUBMIT_FOR_REVIEW");
	}

	private int brandStatus(String status) throws Exception {
		return send(patch("/api/v1/admin/brands/{b}/license-status", brand),
				"{\"licenseStatus\":\"" + status + "\"}", "PLATFORM_BRAND:MANAGE");
	}

	private int send(MockHttpServletRequestBuilder request, String body, String... permissions) throws Exception {
		if (body != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(body);
		}
		return mvc.perform(request.with(steppedUp(permissions))).andReturn().getResponse().getStatus();
	}

	private RequestPostProcessor steppedUp(String... permissions) {
		return jwt().jwt(token -> token.subject(decider.toString()).claim("user_id", decider.toString())
				.claim("auth_strength", "mfa").claim("mfa_at", Instant.now().getEpochSecond())
				.claim("scopes", List.of(Map.of("role", "BRAND_ADMIN", "scope_type", "BRAND", "scope_id",
						brand.toString()))))
				.authorities(List.of(permissions).stream().map(SimpleGrantedAuthority::new)
						.toArray(SimpleGrantedAuthority[]::new));
	}

	private String templateStatus() {
		return jdbc.queryForObject("SELECT publish_status FROM collectible_template WHERE template_id = ?",
				String.class, template);
	}

	/** The entries that carry this test's brand. */
	private List<Map<String, Object>> entries() {
		return jdbc.queryForList("""
				SELECT action, outcome, actor_id, object_type, object_id, state_before -> 'status' ->> 0 AS before,
					state_after -> 'status' ->> 0 AS after, e::text AS whole
				FROM audit_event e WHERE brand_id = ? ORDER BY occurred_at
				""", brand);
	}
}
