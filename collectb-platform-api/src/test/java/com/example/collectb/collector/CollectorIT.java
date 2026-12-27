package com.example.collectb.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.collector.service.CollectorEligibilityPolicy;
import com.example.collectb.collector.service.CollectorEligibilityResult;
import com.example.collectb.collector.service.CollectorEligibilityResult.Eligible;
import com.example.collectb.collector.service.CollectorEligibilityResult.IneligibilityReason;
import com.example.collectb.collector.service.CollectorEligibilityResult.Ineligible;
import com.example.collectb.collector.service.CollectorEligibilityResult.NotFound;

/**
 * Collector module (backlog P2): registration creates the profile, self/admin reads enforce
 * separation, and the eligibility port distinguishes missing / ineligible / eligible collectors.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class CollectorIT {

	private static final String PASSWORD = "Abc12345!";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private CollectorEligibilityPolicy eligibilityPolicy;

	@Autowired
	private com.example.collectb.collector.service.CollectorService collectorService;

	private String login(String email, String password) throws Exception {
		String response = mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"email": "%s", "password": "%s"}
								""".formatted(email, password)))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return response.split("\"accessToken\":\"")[1].split("\"")[0];
	}

	private String register(String email) throws Exception {
		String response = mockMvc.perform(post("/api/v1/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"email": "%s", "displayName": "Collector Test", "password": "%s"}
								""".formatted(email, PASSWORD)))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		return response.split("\"accessToken\":\"")[1].split("\"")[0];
	}

	/** Unauthenticated requests are either rejected with 401 or redirected to the login page, never served. */
	private static ResultMatcher notAuthenticated() {
		return result -> assertThat(result.getResponse().getStatus()).isIn(401, 302);
	}

	private static String newEmail() {
		return "collector-" + UUID.randomUUID() + "@example.com";
	}

	private UUID userIdOf(String email) {
		return jdbc.queryForObject("SELECT user_id FROM platform_user WHERE email = ?", UUID.class, email);
	}

	private UUID collectorIdOf(UUID userId) {
		return jdbc.queryForObject("SELECT collector_id FROM collector WHERE user_id = ?", UUID.class, userId);
	}

	private void setStatus(UUID collectorId, String column, String value) {
		jdbc.update("UPDATE collector SET " + column + " = ? WHERE collector_id = ?", value, collectorId);
	}

	/** Registers a collector and returns {token, userId, collectorId}. */
	private Registered registerCollector() throws Exception {
		String email = newEmail();
		String token = register(email);
		UUID userId = userIdOf(email);
		return new Registered(token, userId, collectorIdOf(userId));
	}

	private record Registered(String token, UUID userId, UUID collectorId) {
	}

	// --- Registration ---------------------------------------------------------------------

	@Test
	void registrationCreatesOneCollectorWithDefaultStatuses() throws Exception {
		String email = newEmail();
		register(email);
		UUID userId = userIdOf(email);

		List<Map<String, Object>> rows = jdbc.queryForList(
				"SELECT * FROM collector WHERE user_id = ?", userId);
		assertThat(rows).hasSize(1);
		Map<String, Object> row = rows.get(0);
		assertThat(row.get("display_name")).isEqualTo("Collector Test");
		assertThat(row.get("account_status")).isEqualTo("ACTIVE");
		assertThat(row.get("eligibility_status")).isEqualTo("ELIGIBLE");
		assertThat(row.get("kyc_status")).isEqualTo("NOT_STARTED");
		assertThat(row.get("onboarding_status")).isEqualTo("NOT_STARTED");
	}

	@Test
	void duplicateRegistrationDoesNotCreateAnotherCollector() throws Exception {
		String email = newEmail();
		register(email);
		UUID userId = userIdOf(email);
		mockMvc.perform(post("/api/v1/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"email": "%s", "displayName": "Again", "password": "%s"}
								""".formatted(email, PASSWORD)))
				.andExpect(status().is4xxClientError());

		Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM collector WHERE user_id = ?", Integer.class, userId);
		assertThat(count).isEqualTo(1);
	}

	@Test
	void everyCollectorActorWithCollectorRoleHasAProfileAndOthersDoNot() {
		List<String> missing = jdbc.queryForList("""
				SELECT u.email FROM platform_user u
				WHERE u.actor_type = 'COLLECTOR'
				  AND EXISTS (SELECT 1 FROM role_assignment ra JOIN role r ON r.role_id = ra.role_id
				              WHERE ra.user_id = u.user_id AND ra.status = 'ACTIVE' AND r.role_name = 'COLLECTOR' AND ra.scope_type = 'COLLECTOR')
				  AND NOT EXISTS (SELECT 1 FROM collector c WHERE c.user_id = u.user_id)
				""", String.class);
		assertThat(missing).as("collector actors without a profile").isEmpty();

		Integer nonCollectors = jdbc.queryForObject("""
				SELECT COUNT(*) FROM collector c JOIN platform_user u ON u.user_id = c.user_id
				WHERE u.email IN ('admin@example.com', 'breviewer2@example.com')
				""", Integer.class);
		assertThat(nonCollectors).isZero();
	}

	// --- Self read ------------------------------------------------------------------------

	@Test
	void collectorReadsOwnProfileWithoutPreferences() throws Exception {
		Registered c = registerCollector();
		mockMvc.perform(get("/api/v1/collectors/me").header("Authorization", "Bearer " + c.token()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.collectorId").value(c.collectorId().toString()))
				.andExpect(jsonPath("$.userId").value(c.userId().toString()))
				.andExpect(jsonPath("$.accountStatus").value("ACTIVE"))
				.andExpect(jsonPath("$.eligibilityStatus").value("ELIGIBLE"))
				.andExpect(jsonPath("$.kycStatus").value("NOT_STARTED"))
				.andExpect(jsonPath("$.onboardingStatus").value("NOT_STARTED"))
				.andExpect(jsonPath("$.preferences").doesNotExist());
	}

	@Test
	void selfReadRequiresAuthenticationAndPermission() throws Exception {
		mockMvc.perform(get("/api/v1/collectors/me")).andExpect(notAuthenticated());
		String brandAdminToken = login("breviewer2@example.com", "abc123");
		mockMvc.perform(get("/api/v1/collectors/me").header("Authorization", "Bearer " + brandAdminToken))
				.andExpect(status().isForbidden());
	}

	@Test
	void collectorsOnlySeeTheirOwnProfile() throws Exception {
		Registered a = registerCollector();
		Registered b = registerCollector();
		mockMvc.perform(get("/api/v1/collectors/me").header("Authorization", "Bearer " + a.token()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.collectorId").value(a.collectorId().toString()));
		mockMvc.perform(get("/api/v1/collectors/me").header("Authorization", "Bearer " + b.token()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.collectorId").value(b.collectorId().toString()));
	}

	@Test
	void selfReadWithPermissionButNoProfileIsNotFound() throws Exception {
		Registered c = registerCollector();
		jdbc.update("DELETE FROM collector WHERE collector_id = ?", c.collectorId());
		try {
			mockMvc.perform(get("/api/v1/collectors/me").header("Authorization", "Bearer " + c.token()))
					.andExpect(status().isNotFound());
		} finally {
			// Restore the profile so the shared test DB keeps the "every collector has a profile" invariant.
			jdbc.update("INSERT INTO collector (user_id, display_name) VALUES (?, ?)", c.userId(), "Collector Test");
		}
	}

	@Test
	void suspendedCollectorCanStillReadOwnProfile() throws Exception {
		Registered c = registerCollector();
		setStatus(c.collectorId(), "account_status", "SUSPENDED");
		mockMvc.perform(get("/api/v1/collectors/me").header("Authorization", "Bearer " + c.token()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.accountStatus").value("SUSPENDED"));
	}

	@Test
	void platformAdminCannotUseSelfReadBecauseItHoldsNoCollectorProfilePermission() throws Exception {
		String adminToken = login("admin@example.com", "abc123");
		mockMvc.perform(get("/api/v1/collectors/me").header("Authorization", "Bearer " + adminToken))
				.andExpect(status().isForbidden());
	}

	// --- Identity account status sync (COL-01) ---------------------------------------------

	private void setUserStatus(String adminToken, UUID userId, String actorType, String accountStatus) throws Exception {
		mockMvc.perform(put("/api/v1/users/" + userId).header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"displayName": "Collector Test", "actorType": "%s", "accountStatus": "%s"}
						""".formatted(actorType, accountStatus)))
				.andExpect(status().isOk());
	}

	private String collectorStatus(UUID collectorId) {
		return jdbc.queryForObject("SELECT account_status FROM collector WHERE collector_id = ?", String.class,
				collectorId);
	}

	@Test
	void suspendingAUserSuspendsTheCollectorAndMakesItIneligibleUntilReactivated() throws Exception {
		Registered c = registerCollector();
		String adminToken = login("admin@example.com", "abc123");
		String actorType = jdbc.queryForObject("SELECT actor_type FROM platform_user WHERE user_id = ?", String.class,
				c.userId());
		assertThat(eligibilityPolicy.evaluate(c.collectorId())).isInstanceOf(Eligible.class);

		setUserStatus(adminToken, c.userId(), actorType, "SUSPENDED");
		assertThat(collectorStatus(c.collectorId())).isEqualTo("SUSPENDED");
		assertThat(eligibilityPolicy.evaluate(c.collectorId())).isEqualTo(
				new Ineligible(c.collectorId(), IneligibilityReason.ACCOUNT_SUSPENDED));

		setUserStatus(adminToken, c.userId(), actorType, "ACTIVE");
		assertThat(collectorStatus(c.collectorId())).isEqualTo("ACTIVE");
		assertThat(eligibilityPolicy.evaluate(c.collectorId())).isInstanceOf(Eligible.class);
	}

	@Test
	void disablingAUserSuspendsAndDeletingItClosesTheCollector() throws Exception {
		Registered c = registerCollector();
		String adminToken = login("admin@example.com", "abc123");
		String actorType = jdbc.queryForObject("SELECT actor_type FROM platform_user WHERE user_id = ?", String.class,
				c.userId());

		setUserStatus(adminToken, c.userId(), actorType, "DISABLED");
		assertThat(collectorStatus(c.collectorId())).isEqualTo("SUSPENDED");

		setUserStatus(adminToken, c.userId(), actorType, "DELETED");
		assertThat(collectorStatus(c.collectorId())).isEqualTo("CLOSED");
		assertThat(eligibilityPolicy.evaluate(c.collectorId())).isEqualTo(
				new Ineligible(c.collectorId(), IneligibilityReason.ACCOUNT_CLOSED));
	}

	@Test
	void reactivatingAUserDoesNotLiftACollectorReviewHoldOrReopenAClosedCollector() throws Exception {
		Registered held = registerCollector();
		Registered closed = registerCollector();
		String adminToken = login("admin@example.com", "abc123");
		setStatus(held.collectorId(), "account_status", "UNDER_REVIEW");

		for (UUID userId : new UUID[] { held.userId(), closed.userId() }) {
			String actorType = jdbc.queryForObject("SELECT actor_type FROM platform_user WHERE user_id = ?",
					String.class, userId);
			setUserStatus(adminToken, userId, actorType, userId.equals(held.userId()) ? "SUSPENDED" : "DELETED");
			setUserStatus(adminToken, userId, actorType, "ACTIVE");
		}

		assertThat(collectorStatus(held.collectorId())).isEqualTo("UNDER_REVIEW");
		assertThat(eligibilityPolicy.evaluate(held.collectorId())).isEqualTo(
				new Ineligible(held.collectorId(), IneligibilityReason.ACCOUNT_UNDER_REVIEW));
		assertThat(collectorStatus(closed.collectorId())).isEqualTo("CLOSED");
	}

	@Test
	void changingTheStatusOfAUserWithoutACollectorProfileStillSucceeds() throws Exception {
		String adminToken = login("admin@example.com", "abc123");
		// the reviewer is a seeded user with no collector profile
		UUID otherId = userIdOf("breviewer1@example.com");
		String otherType = jdbc.queryForObject("SELECT actor_type FROM platform_user WHERE user_id = ?", String.class,
				otherId);
		setUserStatus(adminToken, otherId, otherType, "SUSPENDED");
		try {
			assertThat(jdbc.queryForObject("SELECT account_status FROM platform_user WHERE user_id = ?", String.class,
					otherId)).isEqualTo("SUSPENDED");
		} finally {
			setUserStatus(adminToken, otherId, otherType, "ACTIVE");
		}
	}

	// --- Profile creation when COLLECTOR is granted later (COL-03) --------------------------------

	/** A user who holds no COLLECTOR role and has no profile, as if registered through another path. */
	private UUID userWithoutCollectorRoleOrProfile() throws Exception {
		Registered c = registerCollector();
		jdbc.update("DELETE FROM collector WHERE collector_id = ?", c.collectorId());
		jdbc.update("DELETE FROM role_assignment WHERE user_id = ? AND scope_type = 'COLLECTOR'", c.userId());
		return c.userId();
	}

	private void grantCollectorRole(String adminToken, UUID userId) throws Exception {
		mockMvc.perform(post("/api/v1/users/" + userId + "/roles").header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"roleName": "COLLECTOR", "scopeType": "COLLECTOR"}
						"""))
				.andExpect(status().isCreated());
	}

	private int collectorCount(UUID userId) {
		return jdbc.queryForObject("SELECT count(*) FROM collector WHERE user_id = ?", Integer.class, userId);
	}

	@Test
	void grantingCollectorRoleLaterCreatesTheProfileFromTheUsersDisplayName() throws Exception {
		UUID userId = userWithoutCollectorRoleOrProfile();
		String adminToken = login("admin@example.com", "abc123");
		assertThat(collectorCount(userId)).isZero();

		grantCollectorRole(adminToken, userId);

		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM collector WHERE user_id = ?", userId);
		assertThat(row.get("display_name")).isEqualTo("Collector Test");
		assertThat(row.get("account_status")).isEqualTo("ACTIVE");
		assertThat(row.get("kyc_status")).isEqualTo("NOT_STARTED");
		assertThat(row.get("eligibility_status")).isEqualTo("ELIGIBLE");
		assertThat(row.get("onboarding_status")).isEqualTo("NOT_STARTED");
	}

	@Test
	void grantingCollectorRoleToAUserWhoAlreadyHasAProfileKeepsTheExistingProfile() throws Exception {
		Registered c = registerCollector();
		String adminToken = login("admin@example.com", "abc123");
		setStatus(c.collectorId(), "kyc_status", "VERIFIED");
		jdbc.update("DELETE FROM role_assignment WHERE user_id = ? AND scope_type = 'COLLECTOR'", c.userId());

		grantCollectorRole(adminToken, c.userId());

		assertThat(collectorCount(c.userId())).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT kyc_status FROM collector WHERE collector_id = ?", String.class,
				c.collectorId())).isEqualTo("VERIFIED");
	}

	@Test
	void grantingCollectorRoleToASuspendedUserCreatesASuspendedProfile() throws Exception {
		UUID userId = userWithoutCollectorRoleOrProfile();
		String adminToken = login("admin@example.com", "abc123");
		String actorType = jdbc.queryForObject("SELECT actor_type FROM platform_user WHERE user_id = ?", String.class,
				userId);
		setUserStatus(adminToken, userId, actorType, "SUSPENDED");

		grantCollectorRole(adminToken, userId);

		UUID collectorId = collectorIdOf(userId);
		assertThat(collectorStatus(collectorId)).isEqualTo("SUSPENDED");
		assertThat(eligibilityPolicy.evaluate(collectorId)).isEqualTo(
				new Ineligible(collectorId, IneligibilityReason.ACCOUNT_SUSPENDED));
	}

	// --- Admin read -----------------------------------------------------------------------

	@Test
	void platformAdminReadsAnyCollector() throws Exception {
		Registered c = registerCollector();
		String adminToken = login("admin@example.com", "abc123");
		mockMvc.perform(get("/api/v1/admin/collectors/" + c.collectorId())
						.header("Authorization", "Bearer " + adminToken))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.collectorId").value(c.collectorId().toString()))
				.andExpect(jsonPath("$.preferences").doesNotExist());
		mockMvc.perform(get("/api/v1/admin/collectors/" + UUID.randomUUID())
						.header("Authorization", "Bearer " + adminToken))
				.andExpect(status().isNotFound());
	}

	@Test
	void nonAdminsCannotUseAdminReadAndCannotProbeIds() throws Exception {
		Registered c = registerCollector();
		String brandAdminToken = login("breviewer2@example.com", "abc123");
		// A collector is forbidden even for their own id, and for unknown ids (no existence leak).
		mockMvc.perform(get("/api/v1/admin/collectors/" + c.collectorId())
						.header("Authorization", "Bearer " + c.token()))
				.andExpect(status().isForbidden());
		mockMvc.perform(get("/api/v1/admin/collectors/" + UUID.randomUUID())
						.header("Authorization", "Bearer " + c.token()))
				.andExpect(status().isForbidden());
		mockMvc.perform(get("/api/v1/admin/collectors/" + c.collectorId())
						.header("Authorization", "Bearer " + brandAdminToken))
				.andExpect(status().isForbidden());
		mockMvc.perform(get("/api/v1/admin/collectors/" + c.collectorId()))
				.andExpect(notAuthenticated());
	}

	// --- Eligibility port -----------------------------------------------------------------

	@Test
	void activeAndEligibleCollectorIsEligibleByCollectorIdAndUserId() throws Exception {
		Registered c = registerCollector();
		assertThat(eligibilityPolicy.evaluate(c.collectorId()))
				.isEqualTo(new Eligible(c.collectorId(), c.userId()));
		assertThat(eligibilityPolicy.evaluateByUserId(c.userId()))
				.isEqualTo(new Eligible(c.collectorId(), c.userId()));
	}

	@Test
	void nonActiveAccountsAreIneligibleWithMatchingReason() throws Exception {
		Registered c = registerCollector();
		assertIneligible(c, "account_status", "SUSPENDED", IneligibilityReason.ACCOUNT_SUSPENDED);
		assertIneligible(c, "account_status", "CLOSED", IneligibilityReason.ACCOUNT_CLOSED);
		assertIneligible(c, "account_status", "UNDER_REVIEW", IneligibilityReason.ACCOUNT_UNDER_REVIEW);
	}

	@Test
	void nonEligibleEligibilityStatusIsIneligibleWithMatchingReason() throws Exception {
		Registered c = registerCollector();
		assertIneligible(c, "eligibility_status", "INELIGIBLE", IneligibilityReason.ELIGIBILITY_INELIGIBLE);
		assertIneligible(c, "eligibility_status", "UNDER_REVIEW", IneligibilityReason.ELIGIBILITY_UNDER_REVIEW);
	}

	@Test
	void accountReasonTakesPrecedenceWhenBothFail() throws Exception {
		Registered c = registerCollector();
		setStatus(c.collectorId(), "eligibility_status", "INELIGIBLE");
		assertIneligible(c, "account_status", "SUSPENDED", IneligibilityReason.ACCOUNT_SUSPENDED);
	}

	@Test
	void kycAndOnboardingDoNotGateEligibility() throws Exception {
		Registered c = registerCollector();
		setStatus(c.collectorId(), "kyc_status", "REJECTED");
		setStatus(c.collectorId(), "onboarding_status", "NOT_STARTED");
		assertThat(eligibilityPolicy.evaluate(c.collectorId())).isInstanceOf(Eligible.class);
	}

	@Test
	void missingCollectorIsNotFoundNotIneligible() {
		UUID unknown = UUID.randomUUID();
		CollectorEligibilityResult byCollector = eligibilityPolicy.evaluate(unknown);
		CollectorEligibilityResult byUser = eligibilityPolicy.evaluateByUserId(unknown);
		assertThat(byCollector).isEqualTo(new NotFound(unknown));
		assertThat(byUser).isEqualTo(new NotFound(unknown));
	}

	private void assertIneligible(Registered c, String column, String value, IneligibilityReason reason) {
		setStatus(c.collectorId(), column, value);
		Ineligible expected = new Ineligible(c.collectorId(), reason);
		assertThat(eligibilityPolicy.evaluate(c.collectorId())).isEqualTo(expected);
		assertThat(eligibilityPolicy.evaluateByUserId(c.userId())).isEqualTo(expected);
	}

	@Test
	void createForUserIsIdempotent() throws Exception {
		Registered c = registerCollector();
		com.example.collectb.collector.entity.Collector again = collectorService.createForUser(c.userId(), "Different Name");
		assertThat(again.getCollectorId()).isEqualTo(c.collectorId());
		Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM collector WHERE user_id = ?", Integer.class, c.userId());
		assertThat(count).isEqualTo(1);
	}

	// --- Schema ---------------------------------------------------------------------------

	@Test
	void checkConstraintsRejectUnknownStatusValues() throws Exception {
		Registered c = registerCollector();
		for (String column : List.of("account_status", "eligibility_status", "kyc_status", "onboarding_status")) {
			assertThatThrownBy(() -> setStatus(c.collectorId(), column, "NOT_A_STATUS"))
					.isInstanceOf(DataIntegrityViolationException.class);
		}
	}
}
