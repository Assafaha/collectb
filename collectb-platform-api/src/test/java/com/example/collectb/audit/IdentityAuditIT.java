package com.example.collectb.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.audit.service.AuditWriter;
import com.example.collectb.identity.service.TotpGenerator;
import com.example.collectb.identity.service.MfaFactorService;
import com.jayway.jsonpath.JsonPath;

/** E-04: what the identity endpoints leave in the audit log, through the real security filters. */
@SpringBootTest(properties = "collectb.catalog.allow-development-mfa-bypass=false")
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class IdentityAuditIT {

	private static final String PASSWORD = "Abc12345-secret";
	private static final String BRAND_PORTAL = "collectb-web";

	@Autowired
	private MockMvc mvc;
	@Autowired
	private JdbcTemplate jdbc;
	@MockitoSpyBean
	private AuditWriter audit;

	@Autowired
	private MfaFactorService mfa;
	@Autowired
	private com.example.collectb.identity.service.MfaSecretCipher cipher;

	private String email;
	private String userId;
	private String adminId;

	@BeforeEach
	void registerSomebody() throws Exception {
		email = "audit-" + UUID.randomUUID() + "@example.test";
		assertThat(send(json(post("/api/v1/auth/register"), """
				{"email": "%s", "displayName": "Audited Person", "password": "%s"}""".formatted(email, PASSWORD)))
				.getStatus()).isEqualTo(201);
		userId = idOf(email);
		adminId = idOf("padmin@example.com");
	}

	@Test
	void aRegistrationIsRecordedWithTheAccountTheSignInAndTheToken() {
		assertThat(entries("actor_id = ?", userId)).extracting(row -> row.get("action"))
				.containsExactly("USER_CREATED", "LOGIN_SUCCEEDED", "TOKEN_ISSUED");
		assertThat(entries("actor_id = ?", userId)).allSatisfy(row -> assertThat(row).containsEntry("actor_type", "USER")
				.containsEntry("source_ip", "127.0.0.1").containsEntry("outcome", "SUCCESS"));
	}

	@Test
	void aFailedSignInNamesTheAccountButNotWhoTried() throws Exception {
		MockHttpServletResponse response = login(email, "wrong-" + PASSWORD);

		assertThat(response.getStatus()).isEqualTo(401);
		assertThat(entries("correlation_id = ?::uuid", response.getHeader("X-Correlation-Id"))).singleElement()
				.satisfies(row -> assertThat(row).containsEntry("action", "LOGIN_FAILED")
						.containsEntry("outcome", "FAILURE").containsEntry("actor_type", "UNKNOWN")
						.containsEntry("actor_id", null).containsEntry("object_id", userId)
						.containsEntry("source_ip", "127.0.0.1"));
	}

	@Test
	void whatWasTypedForAnUnknownAccountIsNotStored() throws Exception {
		MockHttpServletResponse response = login("hunter2-in-the-wrong-field", PASSWORD);

		assertThat(response.getStatus()).isEqualTo(401);
		assertThat(entries("correlation_id = ?::uuid", response.getHeader("X-Correlation-Id"))).singleElement()
				.satisfies(row -> assertThat(row).containsEntry("action", "LOGIN_FAILED")
						.containsEntry("object_id", null));
		assertNothingHolds("hunter2");
	}

	@Test
	void theLoginPageTheTokenAndTheSignOutAreRecorded() throws Exception {
		String verifier = "v".repeat(64);
		String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
				MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
		String redirect = "http://127.0.0.1:3001/callback";
		String authorize = "/oauth2/authorize?response_type=code&client_id=collectb-collector&scope=openid&redirect_uri="
				+ redirect + "&code_challenge=" + challenge + "&code_challenge_method=S256&state=s";
		MockHttpSession session = new MockHttpSession();
		send(get(authorize).session(session));
		send(post("/login").session(session).with(csrf()).param("username", email).param("password", "wrong"));
		send(post("/login").session(session).with(csrf()).param("username", email).param("password", PASSWORD));
		String code = send(get(authorize).session(session)).getRedirectedUrl().split("code=")[1].split("&")[0];
		String tokens = send(post("/oauth2/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.param("grant_type", "authorization_code").param("client_id", "collectb-collector").param("code", code)
				.param("redirect_uri", redirect).param("code_verifier", verifier)).getContentAsString();
		String token = JsonPath.read(tokens, "$.access_token");
		send(get("/api/v1/me").header("Authorization", "Bearer " + token));
		send(get("/logout").session(session));
		// signed in on the page only, without a portal: the OIDC sign-out accepts the earlier token and ends the session
		MockHttpSession direct = new MockHttpSession();
		send(post("/login").session(direct).with(csrf()).param("username", email).param("password", PASSWORD));
		send(get("/connect/logout").session(direct).queryParam("id_token_hint",
				(String) JsonPath.read(tokens, "$.id_token")));
		assertThat(direct.isInvalid()).isTrue();

		List<Map<String, Object>> rows = entries("? IN (actor_id, object_id)", userId);
		assertThat(rows).extracting(row -> row.get("action")).as("a request with a token is not a sign-in")
				.containsExactly("USER_CREATED", "LOGIN_SUCCEEDED", "TOKEN_ISSUED", "LOGIN_FAILED", "LOGIN_SUCCEEDED",
						"TOKEN_ISSUED", "LOGOUT", "LOGIN_SUCCEEDED", "LOGOUT");
		assertThat(rows.get(5)).containsEntry("object_type", "CLIENT").containsEntry("object_id", "collectb-collector")
				.containsEntry("after_text", "{\"scopes\": [\"openid\"], \"authStrength\": [\"pwd\"]}");
		assertNothingHolds(token);
		assertNothingHolds(code);
	}

	@Test
	void aTokenThatCannotBeRecordedIsNotHandedOutAndAWrongPasswordStaysWrong() throws Exception {
		org.mockito.Mockito.doThrow(new IllegalStateException("the log is down")).when(audit)
				.recordAlone(org.mockito.ArgumentMatchers.any());

		assertThat(login(email, PASSWORD + "x").getStatus()).isEqualTo(401);
		MockHttpServletResponse right = login(email, PASSWORD);
		assertThat(right.getStatus()).isGreaterThanOrEqualTo(400);
		assertThat(right.getContentAsString()).doesNotContain("accessToken");
		assertThat(send(get("/api/v1/users/roles").with(user(userId))).getStatus()).isEqualTo(403);
		assertThat(send(get("/api/v1/users/" + userId).with(admin())).getContentAsString()).doesNotContain(email);
	}

	@Test
	void aRefusalForAnotherBrandIsRecordedWithThatBrand() throws Exception {
		String code = "e04-" + UUID.randomUUID().toString().substring(0, 8);
		String other = JsonPath.read(send(json(post("/api/v1/brands"), """
				{"brandCode": "%s", "name": "%s", "description": "x"}""".formatted(code, code)).with(admin()))
				.getContentAsString(), "$.brandId");
		List<UUID> brands = List.of(jdbc.queryForObject("SELECT brand_id FROM brand WHERE brand_code = 'POKEMON'",
				UUID.class), UUID.fromString(other));
		RequestPostProcessor adminOfTheFirst = jwt().jwt(token -> token.subject("x").claim("user_id", userId)
				.claim("scopes", List.of(Map.of("role", "BRAND_ADMIN", "scope_type", "BRAND", "scope_id",
						brands.get(0).toString()))));

		assertThat(send(get("/api/v1/brands/" + brands.get(0) + "/users").with(adminOfTheFirst)).getStatus())
				.isEqualTo(200);
		MockHttpServletResponse refused = send(get("/api/v1/brands/" + brands.get(1) + "/users").with(adminOfTheFirst));

		assertThat(refused.getStatus()).isEqualTo(403);
		assertThat(entries("action = 'ACCESS_DENIED' AND actor_id = ?", userId)).singleElement()
				.satisfies(row -> assertThat(row).containsEntry("outcome", "DENIED")
						.containsEntry("brand_id", brands.get(1)).containsEntry("object_type", "ENDPOINT")
						.containsEntry("correlation_id", UUID.fromString(refused.getHeader("X-Correlation-Id")))
						.hasEntrySatisfying("object_id",
								id -> assertThat((String) id).startsWith("BrandPortalController.")));
	}

	@Test
	void aRefusalByTheUrlRulesOrByAServiceIsRecordedAndAnAnonymousOneIsNot() throws Exception {
		assertThat(send(get("/api/v1/admin/brands").with(user(userId))).getStatus()).isEqualTo(403);
		assertThat(send(get("/api/v1/users/" + adminId).with(user(userId))).getStatus()).isEqualTo(403);
		assertThat(entries("action = 'ACCESS_DENIED' AND actor_id = ?", userId)).extracting(row -> row.get("object_id"))
				.containsExactly(null, "UsersController.getUserDetail");

		MockHttpServletResponse anonymous = send(get("/api/v1/me"));
		assertThat(anonymous.getStatus()).isEqualTo(401);
		assertThat(entries("correlation_id = ?::uuid", anonymous.getHeader("X-Correlation-Id"))).isEmpty();
	}

	@Test
	void rolesAndAccountsAreRecordedWithWhoChangedThemAndWhat() throws Exception {
		UUID brand = jdbc.queryForObject("SELECT brand_id FROM brand WHERE brand_code = 'POKEMON'", UUID.class);
		String assignment = JsonPath.read(send(json(post("/api/v1/users/" + userId + "/roles"), """
				{"roleName": "BRAND_EDITOR", "scopeType": "BRAND", "scopeId": "%s"}""".formatted(brand)).with(admin()))
				.getContentAsString(), "$.roleAssignmentId");
		String revoke = "/api/v1/users/" + userId + "/roles/" + assignment + "/revoke";
		assertThat(send(post(revoke).with(admin())).getStatus()).isEqualTo(204);
		send(post(revoke).with(admin())); // again: nothing changes, nothing is recorded
		String account = "{\"displayName\": \"%s\", \"actorType\": \"COLLECTOR\", \"accountStatus\": \"%s\"}";
		send(json(put("/api/v1/users/" + userId), account.formatted("Another Name", "ACTIVE")).with(admin()));
		send(json(put("/api/v1/users/" + userId), account.formatted("Another Name", "SUSPENDED")).with(admin()));

		List<Map<String, Object>> rows = entries("actor_id = '" + adminId + "' AND object_id = ?", userId);
		assertThat(rows).extracting(row -> row.get("action"), row -> row.get("brand_id"), row -> row.get("before_text"),
				row -> row.get("after_text")).containsExactly(
						org.assertj.core.groups.Tuple.tuple("ROLE_ASSIGNED", brand, null,
								"{\"role\": [\"BRAND_EDITOR\"], \"scopeType\": [\"BRAND\"]}"),
						org.assertj.core.groups.Tuple.tuple("ROLE_REVOKED", brand,
								"{\"role\": [\"BRAND_EDITOR\"], \"scopeType\": [\"BRAND\"]}", null),
						org.assertj.core.groups.Tuple.tuple("USER_RENAMED", null, null, null),
						org.assertj.core.groups.Tuple.tuple("PRIVILEGED_READ", null, null, null),
						org.assertj.core.groups.Tuple.tuple("USER_STATUS_CHANGED", null,
								"{\"status\": [\"ACTIVE\"], \"actorType\": [\"COLLECTOR\"]}",
								"{\"status\": [\"SUSPENDED\"], \"actorType\": [\"COLLECTOR\"]}"),
						org.assertj.core.groups.Tuple.tuple("PRIVILEGED_READ", null, null, null));
		assertNothingHolds("Another Name");
	}

	@Test
	void theTemporaryPasswordOfANewAccountIsNotStored() throws Exception {
		String body = send(json(post("/api/v1/users/accounts"), """
				{"email": "made-%s", "displayName": "Made", "actorType": "BRAND_USER"}""".formatted(email))
				.with(admin())).getContentAsString();

		assertThat(entries("action = 'USER_CREATED' AND object_id = ?", (String) JsonPath.read(body, "$.userId")))
				.singleElement().satisfies(row -> assertThat(row).containsEntry("actor_id", adminId));
		assertNothingHolds(JsonPath.read(body, "$.tempPassword"));
	}

	@Test
	void anAdministratorCannotMakeAnAccountThatCouldNotSignIn() throws Exception {
		for (String address : List.of("a\\u0007b@example.com", "x".repeat(320) + "@example.com")) {
			assertThat(send(json(post("/api/v1/users/accounts"), """
					{"email": "%s", "displayName": "Made", "actorType": "BRAND_USER"}""".formatted(address))
					.with(admin())).getStatus()).isEqualTo(400);
		}
	}

	@Test
	void changesToWhatARoleMayDoAreRecorded() throws Exception {
		String name = "E04_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
		String role = JsonPath.read(send(json(post("/api/v1/roles"), """
				{"roleName": "%s", "roleType": "BRAND", "description": "x", "privileged": false}""".formatted(name))
				.with(admin())).getContentAsString(), "$.roleId");
		String permission = JsonPath.read(permission(name + ":READ").getContentAsString(), "$.permissionId");
		String grant = "/api/v1/roles/" + role + "/permissions/" + permission;
		send(put(grant).with(admin()));
		send(put(grant).with(admin())); // already granted
		send(json(put("/api/v1/roles/permissions/" + permission), permissionBody(name + ":WRITE")).with(admin()));
		send(delete(grant).with(admin()));
		send(delete(grant).with(admin())); // already gone
		send(delete("/api/v1/roles/permissions/" + permission).with(admin()));

		String granted = "{\"role\": [\"" + name + "\"], \"permission\": [\"" + name + ":%s\"]}";
		String only = "{\"permission\": [\"" + name + ":%s\"]}";
		assertThat(entries("action = 'ROLE_PERMISSIONS_CHANGED' AND object_id IN ('" + permission + "', ?)", role))
				.extracting(row -> row.get("before_text"), row -> row.get("after_text")).containsExactly(
						org.assertj.core.groups.Tuple.tuple(null, "{\"role\": [\"" + name
								+ "\"], \"roleType\": [\"BRAND\"], \"privileged\": [\"false\"]}"),
						org.assertj.core.groups.Tuple.tuple(null, only.formatted("READ")),
						org.assertj.core.groups.Tuple.tuple(null, granted.formatted("READ")),
						org.assertj.core.groups.Tuple.tuple(only.formatted("READ"), only.formatted("WRITE")),
						org.assertj.core.groups.Tuple.tuple(granted.formatted("WRITE"), null),
						org.assertj.core.groups.Tuple.tuple(only.formatted("WRITE"), null));
	}

	/** SEC-08: on a brand role these would open the whole platform to its holders. */
	@Test
	void onlyAPlatformRoleCanGetAPermissionForThePlatform() throws Exception {
		String brand = role("BRAND");
		String platform = role("PLATFORM");
		String other = JsonPath.read(permission("E08_OTHER:READ").getContentAsString(), "$.permissionId");
		for (String key : List.of("AUDIT_EVENT:READ", "PLATFORM_IDENTITY:MANAGE", "PLATFORM_BRAND:MANAGE")) {
			String id = jdbc.queryForObject("SELECT permission_id::text FROM permission WHERE permission_key = ?",
					String.class, key);
			MockHttpServletResponse refused = send(put("/api/v1/roles/" + brand + "/permissions/" + id).with(admin()));
			assertThat(refused.getStatus()).as(key).isEqualTo(400);
			assertThat(refused.getContentAsString()).contains(key, "PLATFORM", "BRAND");
			assertThat(holders(id, brand)).isZero();

			String grant = "/api/v1/roles/" + platform + "/permissions/" + id;
			try {
				assertThat(send(put(grant).with(admin())).getStatus()).isEqualTo(204);
				assertThat(holders(id, platform)).isOne();
			}
			finally {
				jdbc.update("DELETE FROM role_permission WHERE role_id = ?::uuid", platform);
			}
			assertThat(rename(id, "E08_AWAY:READ")).as(key).isEqualTo(400);
		}
		// nor by giving a permission that a brand role holds such a name afterwards
		assertThat(send(put("/api/v1/roles/" + brand + "/permissions/" + other).with(admin())).getStatus()).isEqualTo(204);
		assertThat(rename(other, "PLATFORM_E08:MANAGE")).isEqualTo(400);
		assertThat(rename(other, "E08_OTHER:WRITE")).isEqualTo(200);
	}

	/** These act on all brands or collectors, so a role of a brand or a collector must not get them (SEC-11). */
	@Test
	void aBrandOrCollectorRoleCannotGetAPermissionOverAllBrands() throws Exception {
		List<String> keys = List.of("PAYOUT:RUN", "PACK_SALE:REFUND", "PACK_MINT:OPERATE", "PURCHASE_RESTRICTION:MANAGE",
				"CHAT:MODERATE_ANY", "COLLECTOR_PROFILE:READ_ANY", "COLLECTOR_PROFILE:SUSPEND_ANY",
				"COLLECTOR_PROFILE:CLOSE_ANY", "SUPPORT_USER:VIEW", "COMPLIANCE_AUDIT:VIEW", "SERVICE_API:INVOKE");
		// a type somebody made up is refused as well
		List<String> refusedRoles = List.of(role("BRAND"), role("COLLECTOR"), role("SHOP"));
		List<String> staffRoles = List.of(role("PLATFORM"), role("SUPPORT"), role("COMPLIANCE"), role("SERVICE"));
		for (String key : keys) {
			String id = jdbc.queryForObject("SELECT permission_id::text FROM permission WHERE permission_key = ?",
					String.class, key);
			for (String role : refusedRoles) {
				MockHttpServletResponse refused = send(put("/api/v1/roles/" + role + "/permissions/" + id).with(admin()));
				assertThat(refused.getStatus()).as(key).isEqualTo(400);
				assertThat(refused.getContentAsString()).contains(key, "COMPLIANCE, PLATFORM, SERVICE, SUPPORT");
				assertThat(holders(id, role)).isZero();
			}
			for (String role : staffRoles) {
				try {
					assertThat(send(put("/api/v1/roles/" + role + "/permissions/" + id).with(admin())).getStatus()).as(key)
							.isEqualTo(204);
				}
				finally {
					jdbc.update("DELETE FROM role_permission WHERE role_id = ?::uuid", role);
				}
			}
			assertThat(rename(id, "E08_AWAY:READ")).as(key).isEqualTo(400);
		}
		String other = JsonPath.read(permission("E11_OTHER:READ").getContentAsString(), "$.permissionId");
		assertThat(rename(other, "E11_OTHER:READ_ANY")).isEqualTo(400);

		// the seed gives none of them to such a role
		assertThat(jdbc.queryForList("""
				SELECT r.role_name || ' ' || p.permission_key FROM role_permission rp
				JOIN role r USING (role_id) JOIN permission p USING (permission_id)
				WHERE r.role_type NOT IN ('PLATFORM', 'SUPPORT', 'COMPLIANCE', 'SERVICE')
					AND (p.permission_key LIKE '%\\_ANY' OR p.permission_key = ANY (string_to_array(?, ',')))
				""", String.class, String.join(",", keys))).isEmpty();
	}

	private int rename(String permission, String key) throws Exception {
		return send(json(put("/api/v1/roles/permissions/" + permission), permissionBody(key)).with(admin())).getStatus();
	}

	private int holders(String permission, String role) {
		return jdbc.queryForObject("SELECT count(*) FROM role_permission WHERE permission_id = ?::uuid AND role_id = ?::uuid",
				Integer.class, permission, role);
	}

	private String role(String type) throws Exception {
		return JsonPath.read(send(json(post("/api/v1/roles"), """
				{"roleName": "E08_%s", "roleType": "%s", "description": "x", "privileged": false}"""
				.formatted(UUID.randomUUID().toString().substring(0, 8).toUpperCase(), type)).with(admin()))
				.getContentAsString(), "$.roleId");
	}

	@Test
	void aPermissionKeyTheLogCannotHoldIsRefused() throws Exception {
		for (String key : List.of("two words:READ", "lower:read", "NOACTION", "A:" + "B".repeat(63))) {
			assertThat(permission(key).getStatus()).as(key).isEqualTo(400);
		}
	}

	@Test
	void platformStaffOpeningPersonalDataIsRecordedAndOnesOwnIsNot() throws Exception {
		String collector = jdbc.queryForObject("SELECT collector_id::text FROM collector WHERE user_id = ?::uuid",
				String.class, userId);
		RequestPostProcessor support = withAuthorities(adminId, "PLATFORM_IDENTITY:MANAGE",
				"COLLECTOR_PROFILE:READ_ANY");
		assertThat(send(get("/api/v1/users/" + userId).with(admin())).getStatus()).isEqualTo(200);
		assertThat(send(get("/api/v1/admin/collectors/" + collector).with(support)).getStatus()).isEqualTo(200);
		assertThat(send(get("/api/v1/users").with(support)).getStatus()).isEqualTo(200);
		assertThat(send(get("/api/v1/users/" + userId).with(user(userId))).getStatus()).isEqualTo(200);

		assertThat(entries("action = 'PRIVILEGED_READ' AND object_id = ?", userId)).singleElement()
				.satisfies(row -> assertThat(row).containsEntry("actor_id", adminId));
		send(get("/api/v1/admin/collectors/" + collector + "/status-history").with(support));
		assertThat(entries("action = 'PRIVILEGED_READ' AND object_type = 'COLLECTOR' AND object_id = ?", collector))
				.hasSize(2);
		String brand = jdbc.queryForObject("SELECT brand_id::text FROM brand WHERE brand_code = 'POKEMON'", String.class);
		for (String path : List.of("/api/v1/admin/brands/", "/api/v1/brands/")) {
			MockHttpServletResponse list = send(get(path + brand + "/users").with(admin()));
			assertThat(list.getStatus()).isEqualTo(200);
			assertThat(entries("action = 'PRIVILEGED_READ' AND brand_id = '" + brand + "' AND correlation_id = ?::uuid",
					list.getHeader("X-Correlation-Id"))).as(path).hasSize(1);
		}
		assertThat(entries("action = 'PRIVILEGED_READ' AND object_type = 'USER' AND object_id IS NULL "
				+ "AND actor_id = ?", adminId)).as("the list of everybody").isNotEmpty();
	}

	@Test
	void theSecondFactorIsRecordedWithoutTheCode() throws Exception {
		assertThat(send(post("/api/v1/me/mfa/totp/enrollment").with(user(userId))).getStatus()).isEqualTo(200);
		send(json(post("/api/v1/me/mfa/totp/enrollment/confirm"), "{\"code\": \"000000\"}").with(user(userId)));

		assertThat(entries("action LIKE 'MFA%' AND actor_id = ?", userId)).singleElement()
				.satisfies(row -> assertThat(row).containsEntry("action", "MFA_FAILED")
						.containsEntry("state_after", null));
	}

	@Test
	void theLifeOfASecondFactorIsRecorded() throws Exception {
		send(post("/api/v1/me/mfa/totp/enrollment").with(user(userId)));
		Map<String, Object> factor = jdbc.queryForMap("SELECT credential_id, secret_ciphertext FROM identity_credential "
				+ "WHERE user_id = ?::uuid AND credential_type = 'MFA_FACTOR'", userId);
		byte[] key = cipher.open((UUID) factor.get("credential_id"), UUID.fromString(userId),
				(String) factor.get("secret_ciphertext"));
		long step = TotpGenerator.stepAt(Instant.now());
		String confirmed = send(json(post("/api/v1/me/mfa/totp/enrollment/confirm"),
				"{\"code\": \"" + TotpGenerator.code(key, step) + "\"}").with(user(userId))).getContentAsString();
		mfa.verify(UUID.fromString(userId), TotpGenerator.code(key, step + 1));
		mfa.verify(UUID.fromString(userId), JsonPath.read(confirmed, "$.codes[0]"));
		assertThat(send(post("/api/v1/me/mfa/recovery-codes").with(user(userId))).getStatus()).isEqualTo(200);
		send(delete("/api/v1/me/mfa/totp").with(user(userId)));
		send(delete("/api/v1/me/mfa/totp").with(user(userId))); // nothing left to turn off

		assertThat(entries("(action LIKE 'MFA%' OR action LIKE 'RECOVERY%') AND actor_id = ?", userId))
				.extracting(row -> row.get("action")).containsExactly("MFA_ENROLLED", "MFA_SUCCEEDED",
						"RECOVERY_CODE_USED", "RECOVERY_CODES_REPLACED", "MFA_DISABLED");
	}

	@Test
	void aCollectorSuspendedByStaffIsRecordedWithoutTheReason() throws Exception {
		String collector = jdbc.queryForObject("SELECT collector_id::text FROM collector WHERE user_id = ?::uuid",
				String.class, userId);
		assertThat(send(json(post("/api/v1/admin/collectors/" + collector + "/suspend"), "{\"reason\": \"Said-too-much\"}")
				.with(withAuthorities(adminId, "PLATFORM_IDENTITY:MANAGE", "COLLECTOR_PROFILE:SUSPEND_ANY"))).getStatus())
				.isEqualTo(200);

		assertThat(entries("action = 'USER_STATUS_CHANGED' AND object_id = ?", collector)).singleElement()
				.satisfies(row -> assertThat(row).containsEntry("actor_id", adminId)
						.containsEntry("before_text", "{\"status\": [\"ACTIVE\"]}")
						.containsEntry("after_text", "{\"status\": [\"SUSPENDED\"]}"));
		assertNothingHolds("Said-too-much");
	}

	@Test
	void aChangeThatCannotBeRecordedDoesNotHappen() throws Exception {
		org.mockito.Mockito.doThrow(new IllegalStateException("the log is down"))
				.when(org.springframework.test.util.AopTestUtils.<AuditWriter>getUltimateTargetObject(audit))
				.record(org.mockito.ArgumentMatchers.any());

		assertThat(send(json(put("/api/v1/users/" + userId), "{\"displayName\": \"Audited Person\", "
				+ "\"actorType\": \"COLLECTOR\", \"accountStatus\": \"SUSPENDED\"}").with(admin())).getStatus())
				.isGreaterThanOrEqualTo(400);
		assertThat(jdbc.queryForObject("SELECT account_status FROM platform_user WHERE user_id = ?::uuid", String.class,
				userId)).isEqualTo("ACTIVE");
	}

	@Test
	void aCollectorTurnedAwayFromTheBrandPortalIsRecorded() throws Exception {
		MockHttpSession session = new MockHttpSession();
		send(post("/login").session(session).with(csrf()).param("username", email).param("password", PASSWORD));
		MockHttpServletResponse refused = send(get("/oauth2/authorize?response_type=code&client_id="
				+ BRAND_PORTAL + "&scope=openid&redirect_uri=http://127.0.0.1:3000/callback&code_challenge=" + "c".repeat(43)
				+ "&code_challenge_method=S256&state=s").session(session));

		assertThat(refused.getRedirectedUrl()).endsWith("/login?notAllowed");
		assertThat(entries("action = 'ACCESS_DENIED' AND actor_id = ?", userId)).singleElement()
				.satisfies(row -> assertThat(row).containsEntry("object_type", "CLIENT")
						.containsEntry("object_id", BRAND_PORTAL));
	}

	// ---- helpers ----

	private MockHttpServletResponse permission(String key) throws Exception {
		return send(json(post("/api/v1/roles/permissions"), permissionBody(key)).with(admin()));
	}

	private static String permissionBody(String key) {
		return "{\"permissionKey\": \"" + key + "\", \"resourceType\": \"E04\", \"action\": \"X\", \"description\": \"x\"}";
	}

	/** No entry about these people holds their e-mail address or password either. */
	private void assertNothingHolds(String secret) {
		for (String value : List.of(secret, email, PASSWORD)) {
			assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_event e WHERE strpos(e::text, ?) > 0",
					Integer.class, value)).isZero();
		}
	}

	private List<Map<String, Object>> entries(String where, String value) {
		return jdbc.queryForList("SELECT *, state_before::text AS before_text, state_after::text AS after_text "
				+ "FROM audit_event WHERE " + where + " ORDER BY occurred_at", value);
	}

	private MockHttpServletResponse login(String who, String password) throws Exception {
		return send(json(post("/api/v1/auth/login"),
				"{\"email\": \"" + who + "\", \"password\": \"" + password + "\"}"));
	}

	/** An error the container would answer with 500 is thrown by MockMvc; here it counts as one. */
	private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
		try {
			return mvc.perform(request).andReturn().getResponse();
		}
		catch (jakarta.servlet.ServletException | IllegalStateException ex) {
			MockHttpServletResponse failed = new MockHttpServletResponse();
			failed.setStatus(500);
			return failed;
		}
	}

	private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
		return request.contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private String idOf(String address) {
		return jdbc.queryForObject("SELECT user_id::text FROM platform_user WHERE email = ?", String.class, address);
	}

	private RequestPostProcessor admin() {
		return withAuthorities(adminId, "PLATFORM_IDENTITY:MANAGE", "PLATFORM_BRAND:MANAGE");
	}

	private static RequestPostProcessor user(String id) {
		return withAuthorities(id);
	}

	private static RequestPostProcessor withAuthorities(String id, String... authorities) {
		return jwt().jwt(token -> token.subject(id).claim("user_id", id).claim("auth_strength", "mfa_pwd")
				.claim("mfa_at", Instant.now().getEpochSecond())).authorities(Arrays.stream(authorities)
						.map(SimpleGrantedAuthority::new).toArray(SimpleGrantedAuthority[]::new));
	}
}
