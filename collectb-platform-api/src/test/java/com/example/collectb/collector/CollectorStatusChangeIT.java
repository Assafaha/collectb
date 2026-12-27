package com.example.collectb.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.collector.service.CollectorEligibilityPolicy;
import com.example.collectb.collector.service.CollectorEligibilityResult.Eligible;
import com.example.collectb.collector.service.CollectorEligibilityResult.IneligibilityReason;
import com.example.collectb.collector.service.CollectorEligibilityResult.Ineligible;

/**
 * COL-02: admin suspend / reinstate / close of a collector, its permissions, the interim status history, and
 * how an admin hold interacts with the Identity status sync (COL-01).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class CollectorStatusChangeIT {

	private static final String PASSWORD = "Abc12345!";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private CollectorEligibilityPolicy eligibilityPolicy;

	private String login(String email, String password) throws Exception {
		String response = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "password": "%s"}
						""".formatted(email, password)))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		return response.split("\"accessToken\":\"")[1].split("\"")[0];
	}

	private String adminToken() throws Exception {
		return login("admin@example.com", "abc123");
	}

	private record Registered(String token, UUID userId, UUID collectorId) {
	}

	private Registered registerCollector() throws Exception {
		String email = "collector-" + UUID.randomUUID() + "@example.com";
		String response = mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Collector Test", "password": "%s"}
						""".formatted(email, PASSWORD)))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		String token = response.split("\"accessToken\":\"")[1].split("\"")[0];
		UUID userId = jdbc.queryForObject("SELECT user_id FROM platform_user WHERE email = ?", UUID.class, email);
		UUID collectorId = jdbc.queryForObject("SELECT collector_id FROM collector WHERE user_id = ?", UUID.class,
				userId);
		return new Registered(token, userId, collectorId);
	}

	private ResultActions act(String token, UUID collectorId, String verb, String body) throws Exception {
		var request = post("/api/v1/admin/collectors/" + collectorId + "/" + verb)
				.contentType(MediaType.APPLICATION_JSON).content(body);
		if (token != null) {
			request = request.header("Authorization", "Bearer " + token);
		}
		return mockMvc.perform(request);
	}

	private ResultActions actReason(String token, UUID collectorId, String verb, String reason)
			throws Exception {
		return act(token, collectorId, verb, "{\"reason\": \"" + reason + "\"}");
	}

	private ResultActions act(String token, UUID collectorId, String verb) throws Exception {
		return act(token, collectorId, verb, "{\"reason\": \"test reason\"}");
	}

	private String collectorStatus(UUID collectorId) {
		return jdbc.queryForObject("SELECT account_status FROM collector WHERE collector_id = ?", String.class,
				collectorId);
	}

	private int historyRows(UUID collectorId) {
		return jdbc.queryForObject("SELECT count(*) FROM collector_status_change WHERE collector_id = ?",
				Integer.class, collectorId);
	}

	private void setUserStatus(String adminToken, UUID userId, String accountStatus) throws Exception {
		String actorType = jdbc.queryForObject("SELECT actor_type FROM platform_user WHERE user_id = ?", String.class,
				userId);
		mockMvc.perform(put("/api/v1/users/" + userId).header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"displayName": "Collector Test", "actorType": "%s", "accountStatus": "%s"}
						""".formatted(actorType, accountStatus)))
				.andExpect(status().isOk());
	}

	// --- Authorization -------------------------------------------------------------------------

	@Test
	void platformAdminCanSuspendReinstateAndClose() throws Exception {
		String admin = adminToken();
		Registered c = registerCollector();

		act(admin, c.collectorId(), "suspend").andExpect(status().isOk())
				.andExpect(jsonPath("$.accountStatus").value("SUSPENDED"));
		act(admin, c.collectorId(), "reinstate").andExpect(status().isOk())
				.andExpect(jsonPath("$.accountStatus").value("ACTIVE"));
		act(admin, c.collectorId(), "close").andExpect(status().isOk())
				.andExpect(jsonPath("$.accountStatus").value("CLOSED"));
		assertThat(collectorStatus(c.collectorId())).isEqualTo("CLOSED");
	}

	@Test
	void callersWithoutThePermissionAreForbiddenAndNothingChanges() throws Exception {
		Registered target = registerCollector();
		Registered other = registerCollector();
		List<String> tokens = List.of(login("breviewer2@example.com", "abc123"), login("breviewer1@example.com", "abc123"),
				other.token(), target.token());

		for (String token : tokens) {
			for (String verb : List.of("suspend", "reinstate", "close")) {
				act(token, target.collectorId(), verb).andExpect(status().isForbidden());
			}
		}
		assertThat(collectorStatus(target.collectorId())).isEqualTo("ACTIVE");
		assertThat(historyRows(target.collectorId())).isZero();
	}

	@Test
	void unauthenticatedCallersAreNotServed() throws Exception {
		Registered c = registerCollector();

		for (String verb : List.of("suspend", "reinstate", "close")) {
			// with a valid CSRF token the request reaches authentication, which must refuse it
			int code = mockMvc.perform(post("/api/v1/admin/collectors/" + c.collectorId() + "/" + verb).with(csrf())
					.contentType(MediaType.APPLICATION_JSON).content("{\"reason\": \"test reason\"}")).andReturn()
					.getResponse().getStatus();
			assertThat(code).isIn(401, 302);
		}
		assertThat(collectorStatus(c.collectorId())).isEqualTo("ACTIVE");
		assertThat(historyRows(c.collectorId())).isZero();
	}

	@Test
	void anUnknownIdIsNotFoundForAnAdminButForbiddenForAnyoneElse() throws Exception {
		UUID unknown = UUID.randomUUID();

		act(adminToken(), unknown, "suspend").andExpect(status().isNotFound());
		act(login("breviewer2@example.com", "abc123"), unknown, "suspend").andExpect(status().isForbidden());
	}

	@Test
	void thePermissionKeysFollowResourceAction() {
		List<String> keys = jdbc.queryForList(
				"SELECT permission_key FROM permission WHERE permission_key IN ('COLLECTOR_PROFILE:SUSPEND_ANY', 'COLLECTOR_PROFILE:CLOSE_ANY') AND permission_key = resource_type || ':' || action",
				String.class);
		assertThat(keys).containsExactlyInAnyOrder("COLLECTOR_PROFILE:SUSPEND_ANY", "COLLECTOR_PROFILE:CLOSE_ANY");
	}

	// --- Validation and behaviour ---------------------------------------------------------------

	@Test
	void aMissingBlankOrTooLongReasonIsRejected() throws Exception {
		String admin = adminToken();
		Registered c = registerCollector();

		act(admin, c.collectorId(), "suspend", "{}").andExpect(status().isBadRequest());
		act(admin, c.collectorId(), "suspend", "{\"reason\": \"   \"}").andExpect(status().isBadRequest());
		act(admin, c.collectorId(), "suspend", "{\"reason\": \"" + "x".repeat(1001) + "\"}")
				.andExpect(status().isBadRequest());
		assertThat(collectorStatus(c.collectorId())).isEqualTo("ACTIVE");
		assertThat(historyRows(c.collectorId())).isZero();
	}

	@Test
	void suspendRecordsActorReasonAndSourceAndMakesTheCollectorIneligibleUntilReinstated() throws Exception {
		String admin = adminToken();
		UUID adminId = jdbc.queryForObject("SELECT user_id FROM platform_user WHERE email = 'admin@example.com'",
				UUID.class);
		Registered c = registerCollector();

		actReason(admin, c.collectorId(), "suspend", "  Chargeback fraud  ").andExpect(status().isOk());

		Map<String, Object> row = jdbc.queryForMap(
				"SELECT * FROM collector_status_change WHERE collector_id = ?", c.collectorId());
		assertThat(row.get("from_status")).isEqualTo("ACTIVE");
		assertThat(row.get("to_status")).isEqualTo("SUSPENDED");
		assertThat(row.get("source")).isEqualTo("ADMIN");
		assertThat(row.get("actor_user_id")).isEqualTo(adminId);
		assertThat(row.get("reason")).isEqualTo("Chargeback fraud");
		assertThat(jdbc.queryForObject("SELECT suspension_source FROM collector WHERE collector_id = ?",
				String.class, c.collectorId())).isEqualTo("ADMIN");
		assertThat(eligibilityPolicy.evaluate(c.collectorId()))
				.isEqualTo(new Ineligible(c.collectorId(), IneligibilityReason.ACCOUNT_SUSPENDED));

		act(admin, c.collectorId(), "reinstate").andExpect(status().isOk());
		assertThat(eligibilityPolicy.evaluate(c.collectorId())).isInstanceOf(Eligible.class);
		assertThat(jdbc.queryForObject("SELECT suspension_source FROM collector WHERE collector_id = ?",
				String.class, c.collectorId())).isNull();
	}

	@Test
	void closeIsAllowedFromActiveSuspendedAndUnderReview() throws Exception {
		String admin = adminToken();
		Registered active = registerCollector();
		Registered suspended = registerCollector();
		Registered review = registerCollector();
		act(admin, suspended.collectorId(), "suspend").andExpect(status().isOk());
		jdbc.update("UPDATE collector SET account_status = 'UNDER_REVIEW' WHERE collector_id = ?",
				review.collectorId());

		for (Registered c : List.of(active, suspended, review)) {
			act(admin, c.collectorId(), "close").andExpect(status().isOk());
			assertThat(collectorStatus(c.collectorId())).isEqualTo("CLOSED");
		}
		assertThat(eligibilityPolicy.evaluate(active.collectorId()))
				.isEqualTo(new Ineligible(active.collectorId(), IneligibilityReason.ACCOUNT_CLOSED));
	}

	@Test
	void illegalTransitionsAreConflictsAndWriteNoHistory() throws Exception {
		String admin = adminToken();
		Registered active = registerCollector();
		Registered closed = registerCollector();
		Registered review = registerCollector();
		act(admin, closed.collectorId(), "close").andExpect(status().isOk());
		jdbc.update("UPDATE collector SET account_status = 'UNDER_REVIEW' WHERE collector_id = ?",
				review.collectorId());

		act(admin, active.collectorId(), "reinstate").andExpect(status().isConflict());
		for (String verb : List.of("suspend", "reinstate", "close")) {
			act(admin, closed.collectorId(), verb).andExpect(status().isConflict());
		}
		act(admin, review.collectorId(), "suspend").andExpect(status().isConflict());
		act(admin, review.collectorId(), "reinstate").andExpect(status().isConflict());

		act(admin, active.collectorId(), "suspend").andExpect(status().isOk());
		act(admin, active.collectorId(), "suspend").andExpect(status().isConflict());

		assertThat(historyRows(active.collectorId())).isEqualTo(1);
		assertThat(historyRows(closed.collectorId())).isEqualTo(1);
		assertThat(historyRows(review.collectorId())).isZero();
		assertThat(collectorStatus(review.collectorId())).isEqualTo("UNDER_REVIEW");
	}

	// --- Interplay with the Identity status sync (COL-01) -------------------------------------------

	@Test
	void anAdminHoldSurvivesAnIdentitySuspendAndReactivate() throws Exception {
		String admin = adminToken();
		Registered c = registerCollector();
		act(admin, c.collectorId(), "suspend").andExpect(status().isOk());

		setUserStatus(admin, c.userId(), "SUSPENDED");
		setUserStatus(admin, c.userId(), "ACTIVE");

		assertThat(collectorStatus(c.collectorId())).isEqualTo("SUSPENDED");
		assertThat(eligibilityPolicy.evaluate(c.collectorId()))
				.isEqualTo(new Ineligible(c.collectorId(), IneligibilityReason.ACCOUNT_SUSPENDED));
		assertThat(historyRows(c.collectorId())).isEqualTo(1);
		act(admin, c.collectorId(), "reinstate").andExpect(status().isOk());
	}

	@Test
	void anIdentitySuspensionIsStillRestoredByReactivationAndRecordedAsASyncChange() throws Exception {
		String admin = adminToken();
		Registered c = registerCollector();

		setUserStatus(admin, c.userId(), "SUSPENDED");
		assertThat(jdbc.queryForObject("SELECT suspension_source FROM collector WHERE collector_id = ?",
				String.class, c.collectorId())).isEqualTo("IDENTITY");
		setUserStatus(admin, c.userId(), "ACTIVE");

		assertThat(collectorStatus(c.collectorId())).isEqualTo("ACTIVE");
		List<Map<String, Object>> rows = jdbc.queryForList(
				"SELECT * FROM collector_status_change WHERE collector_id = ? ORDER BY changed_at", c.collectorId());
		assertThat(rows).hasSize(2);
		assertThat(rows).allSatisfy(r -> {
			assertThat(r.get("source")).isEqualTo("IDENTITY_SYNC");
			assertThat(r.get("actor_user_id")).isNull();
		});
	}

	@Test
	void identityDeletionClosesAnAdminSuspendedCollectorAndAdminCloseIsNotUndoneByReactivation() throws Exception {
		String admin = adminToken();
		Registered suspended = registerCollector();
		Registered closed = registerCollector();
		act(admin, suspended.collectorId(), "suspend").andExpect(status().isOk());
		act(admin, closed.collectorId(), "close").andExpect(status().isOk());

		setUserStatus(admin, suspended.userId(), "DELETED");
		setUserStatus(admin, closed.userId(), "SUSPENDED");
		setUserStatus(admin, closed.userId(), "ACTIVE");

		assertThat(collectorStatus(suspended.collectorId())).isEqualTo("CLOSED");
		assertThat(collectorStatus(closed.collectorId())).isEqualTo("CLOSED");
	}

	@Test
	void anIdentitySuspendedCollectorCannotBeReinstatedByAnAdmin() throws Exception {
		String admin = adminToken();
		Registered c = registerCollector();
		setUserStatus(admin, c.userId(), "SUSPENDED");

		act(admin, c.collectorId(), "reinstate").andExpect(status().isConflict());
		assertThat(collectorStatus(c.collectorId())).isEqualTo("SUSPENDED");
	}

	@Test
	void anAdminSuspendedCollectorIsNotReinstatedWhileTheUserAccountIsNotActive() throws Exception {
		String admin = adminToken();
		Registered c = registerCollector();
		act(admin, c.collectorId(), "suspend").andExpect(status().isOk());
		setUserStatus(admin, c.userId(), "DISABLED");

		act(admin, c.collectorId(), "reinstate").andExpect(status().isConflict());

		setUserStatus(admin, c.userId(), "ACTIVE");
		act(admin, c.collectorId(), "reinstate").andExpect(status().isOk());
	}

	// --- History -----------------------------------------------------------------------------

	@Test
	void theStatusHistoryIsReturnedInOrderToAdminsOnly() throws Exception {
		String admin = adminToken();
		Registered c = registerCollector();
		actReason(admin, c.collectorId(), "suspend", "first").andExpect(status().isOk());
		actReason(admin, c.collectorId(), "reinstate", "second").andExpect(status().isOk());

		mockMvc.perform(get("/api/v1/admin/collectors/" + c.collectorId() + "/status-history")
				.header("Authorization", "Bearer " + admin))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(2))
				.andExpect(jsonPath("$[0].toStatus").value("SUSPENDED"))
				.andExpect(jsonPath("$[0].reason").value("first"))
				.andExpect(jsonPath("$[1].toStatus").value("ACTIVE"))
				.andExpect(jsonPath("$[1].source").value("ADMIN"));
		mockMvc.perform(get("/api/v1/admin/collectors/" + c.collectorId() + "/status-history")
				.header("Authorization", "Bearer " + c.token())).andExpect(status().isForbidden());
		mockMvc.perform(get("/api/v1/admin/collectors/" + UUID.randomUUID() + "/status-history")
				.header("Authorization", "Bearer " + admin)).andExpect(status().isNotFound());
	}

	// --- Review follow-ups --------------------------------------------------------------------

	@Test
	void aMissingBodyIsRejected() throws Exception {
		Registered c = registerCollector();

		mockMvc.perform(post("/api/v1/admin/collectors/" + c.collectorId() + "/suspend")
				.header("Authorization", "Bearer " + adminToken()).contentType(MediaType.APPLICATION_JSON))
				.andExpect(status().isBadRequest());
		assertThat(collectorStatus(c.collectorId())).isEqualTo("ACTIVE");
	}

	@Test
	void reinstateAndCloseEachWriteOneHistoryRowAndCloseClearsTheSuspensionSource() throws Exception {
		String admin = adminToken();
		Registered c = registerCollector();
		act(admin, c.collectorId(), "suspend").andExpect(status().isOk());
		act(admin, c.collectorId(), "reinstate").andExpect(status().isOk());
		act(admin, c.collectorId(), "suspend").andExpect(status().isOk());
		act(admin, c.collectorId(), "close").andExpect(status().isOk());

		List<Map<String, Object>> rows = jdbc.queryForList(
				"SELECT from_status, to_status, source FROM collector_status_change WHERE collector_id = ? ORDER BY changed_at",
				c.collectorId());
		assertThat(rows).extracting(r -> r.get("from_status") + ">" + r.get("to_status"))
				.containsExactly("ACTIVE>SUSPENDED", "SUSPENDED>ACTIVE", "ACTIVE>SUSPENDED", "SUSPENDED>CLOSED");
		assertThat(rows).allSatisfy(r -> assertThat(r.get("source")).isEqualTo("ADMIN"));
		assertThat(jdbc.queryForObject("SELECT suspension_source FROM collector WHERE collector_id = ?",
				String.class, c.collectorId())).isNull();
	}

	@Test
	void anIdentityDeletionOfAnAdminSuspendedUserIsRecordedAsASyncCloseWithoutAnActor() throws Exception {
		String admin = adminToken();
		Registered c = registerCollector();
		act(admin, c.collectorId(), "suspend").andExpect(status().isOk());

		setUserStatus(admin, c.userId(), "DELETED");

		Map<String, Object> row = jdbc.queryForMap(
				"SELECT * FROM collector_status_change WHERE collector_id = ? ORDER BY changed_at DESC LIMIT 1",
				c.collectorId());
		assertThat(row.get("from_status")).isEqualTo("SUSPENDED");
		assertThat(row.get("to_status")).isEqualTo("CLOSED");
		assertThat(row.get("source")).isEqualTo("IDENTITY_SYNC");
		assertThat(row.get("actor_user_id")).isNull();
	}

	@Test
	void aDeletedUserAccountBlocksReinstateAndAnIdentitySuspendDoesNotTouchAReviewHold() throws Exception {
		String admin = adminToken();
		Registered c = registerCollector();
		Registered review = registerCollector();
		act(admin, c.collectorId(), "suspend").andExpect(status().isOk());
		jdbc.update("UPDATE collector SET account_status = 'UNDER_REVIEW' WHERE collector_id = ?",
				review.collectorId());

		jdbc.update("UPDATE platform_user SET account_status = 'DELETED' WHERE user_id = ?", c.userId());
		act(admin, c.collectorId(), "reinstate").andExpect(status().isConflict());
		setUserStatus(admin, review.userId(), "SUSPENDED");

		assertThat(collectorStatus(review.collectorId())).isEqualTo("UNDER_REVIEW");
		assertThat(historyRows(review.collectorId())).isZero();
	}

	@Test
	void aSuspendedRowWithoutASourceIsTreatedAsIdentityLiftedByReactivationAndNotReinstatableByAnAdmin()
			throws Exception {
		String admin = adminToken();
		Registered c = registerCollector();
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED', suspension_source = NULL WHERE collector_id = ?",
				c.collectorId());

		act(admin, c.collectorId(), "reinstate").andExpect(status().isConflict());
		setUserStatus(admin, c.userId(), "SUSPENDED");
		setUserStatus(admin, c.userId(), "ACTIVE");

		assertThat(collectorStatus(c.collectorId())).isEqualTo("ACTIVE");
	}
}
