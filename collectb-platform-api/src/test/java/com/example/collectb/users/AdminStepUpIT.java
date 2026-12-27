package com.example.collectb.users;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.example.collectb.PostgresTestcontainerConfiguration;

/**
 * Platform administration needs a second factor (M-04, D-09). Every operation is called first with tokens that are
 * identical to the accepted one except for the factor (password only, no claim, a stale factor) and is refused,
 * then succeeds with a fresh one.
 */
@SpringBootTest(properties = "collectb.catalog.allow-development-mfa-bypass=false")
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class AdminStepUpIT {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void roleAndPermissionAdministrationNeedASecondFactor() throws Exception {
		String suffix = suffix().toUpperCase();
		String roleId = json(assertStepUp(() -> body(post("/api/v1/roles"),
				"{\"roleName\":\"M04_" + suffix + "\",\"roleType\":\"BRAND\",\"description\":\"x\",\"privileged\":false}")),
				"roleId");
		String permissionId = json(assertStepUp(() -> body(post("/api/v1/roles/permissions"),
				"{\"permissionKey\":\"M04_" + suffix + ":READ\",\"resourceType\":\"M04_" + suffix
						+ "\",\"action\":\"READ\",\"description\":\"x\"}")),
				"permissionId");
		assertStepUp(() -> body(put("/api/v1/roles/permissions/" + permissionId),
				"{\"permissionKey\":\"M04_" + suffix + ":READ\",\"resourceType\":\"M04_" + suffix
						+ "\",\"action\":\"READ\",\"description\":\"y\"}"));
		assertStepUp(() -> put("/api/v1/roles/" + roleId + "/permissions/" + permissionId));
		assertStepUp(() -> delete("/api/v1/roles/" + roleId + "/permissions/" + permissionId));
		assertStepUp(() -> delete("/api/v1/roles/permissions/" + permissionId));
	}

	@Test
	void accountsAndRoleAssignmentsNeedASecondFactor() throws Exception {
		String email = "m04-" + suffix() + "@example.com";
		String userId = json(assertStepUp(() -> body(post("/api/v1/users/accounts"),
				"{\"email\":\"" + email + "\",\"displayName\":\"M04\",\"actorType\":\"BRAND_USER\"}")), "userId");
		assertStepUp(() -> body(put("/api/v1/users/" + userId),
				"{\"displayName\":\"M04b\",\"actorType\":\"BRAND_USER\",\"accountStatus\":\"ACTIVE\"}"));

		String assignment = json(assertStepUp(() -> body(post("/api/v1/users/" + userId + "/roles"),
				"{\"roleName\":\"BRAND_EDITOR\",\"scopeType\":\"BRAND\",\"scopeId\":\"" + pokemon() + "\"}")),
				"roleAssignmentId");
		assertStepUp(() -> post("/api/v1/users/" + userId + "/roles/" + assignment + "/revoke"));

		String granted = json(assertStepUp(() -> body(post("/api/v1/users"),
				"{\"brandId\":\"" + pokemon() + "\",\"email\":\"" + email + "\",\"roleName\":\"BRAND_EDITOR\"}")),
				"roleAssignmentId");
		assertStepUp(() -> post("/api/v1/users/" + granted + "/revoke?brandId=" + pokemon()));
	}

	@Test
	void teamAccessAndAdminBrandGrantsNeedASecondFactor() throws Exception {
		String email = "m04-" + suffix() + "@example.com";
		accepted(body(post("/api/v1/users/accounts"),
				"{\"email\":\"" + email + "\",\"displayName\":\"M04\",\"actorType\":\"BRAND_USER\"}"));
		String grant = "{\"email\":\"" + email + "\",\"roleName\":\"BRAND_EDITOR\"}";

		for (String base : List.of("/api/v1/brands/" + pokemon() + "/users",
				"/api/v1/admin/brands/" + pokemon() + "/users")) {
			String assignment = json(assertStepUp(() -> body(post(base), grant)), "roleAssignmentId");
			assertStepUp(() -> post(base + "/" + assignment + "/revoke"));
		}
	}

	@Test
	void aBrandAdminNeedsASecondFactorToo() throws Exception {
		String email = "m04-" + suffix() + "@example.com";
		accepted(body(post("/api/v1/users/accounts"),
				"{\"email\":\"" + email + "\",\"displayName\":\"M04\",\"actorType\":\"BRAND_USER\"}"));
		String url = "/api/v1/brands/" + pokemon() + "/users";
		String grant = "{\"email\":\"" + email + "\",\"roleName\":\"BRAND_EDITOR\"}";

		assertThat(status(body(post(url), grant).with(brandAdmin("pwd", now())))).isEqualTo(403);
		assertThat(status(body(post(url), grant).with(brandAdmin("mfa_pwd", now())))).isBetween(200, 299);
	}

	@Test
	void brandLicenceStatusNeedsASecondFactor() throws Exception {
		String code = "M04" + suffix().toUpperCase();
		String brandId = json(accepted(body(post("/api/v1/brands"),
				"{\"brandCode\":\"" + code + "\",\"name\":\"" + code + "\",\"description\":null}")), "brandId");
		for (String status : List.of("ACTIVE", "SUSPENDED", "TERMINATED")) {
			assertStepUp(() -> body(patch("/api/v1/admin/brands/" + brandId + "/license-status"),
					"{\"licenseStatus\":\"" + status + "\"}"));
		}
	}

	private interface RequestFactory {
		MockHttpServletRequestBuilder create() throws Exception;
	}

	/** Refused without a fresh second factor, accepted with one; returns the accepted body. */
	private String assertStepUp(RequestFactory request) throws Exception {
		assertThat(status(request.create().with(admin("pwd", now())))).isEqualTo(403);
		assertThat(status(request.create().with(admin(null, null)))).isEqualTo(403);
		assertThat(status(request.create().with(admin("mfa_pwd", now() - 3600)))).isEqualTo(403);
		return accepted(request.create());
	}

	private String accepted(MockHttpServletRequestBuilder request) throws Exception {
		var response = mockMvc.perform(request.with(admin("mfa_pwd", now()))).andReturn().getResponse();
		assertThat(response.getStatus()).as(response.getContentAsString()).isBetween(200, 299);
		return response.getContentAsString();
	}

	private int status(MockHttpServletRequestBuilder request) throws Exception {
		return mockMvc.perform(request).andReturn().getResponse().getStatus();
	}

	private RequestPostProcessor admin(String strength, Long mfaAt) {
		return token("admin@example.com", List.of(), strength, mfaAt, "PLATFORM_IDENTITY:MANAGE",
				"PLATFORM_BRAND:MANAGE", "ROLE_PLATFORM_ADMIN");
	}

	private RequestPostProcessor brandAdmin(String strength, Long mfaAt) {
		return token("breviewer1@example.com",
				List.of(Map.of("role", "BRAND_ADMIN", "scope_type", "BRAND", "scope_id", pokemon())), strength,
				mfaAt);
	}

	private RequestPostProcessor token(String email, List<Map<String, String>> scopes, String strength, Long mfaAt,
			String... authorities) {
		String userId = jdbc.queryForObject("select user_id::text from platform_user where email = ?", String.class,
				email);
		return jwt().jwt(jwt -> {
			jwt.subject(email).claim("user_id", userId).claim("scopes", scopes);
			if (strength != null) {
				jwt.claim("auth_strength", strength);
			}
			if (mfaAt != null) {
				jwt.claim("mfa_at", mfaAt);
			}
		}).authorities(java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new)
				.toArray(SimpleGrantedAuthority[]::new));
	}

	private String pokemon() {
		return jdbc.queryForObject("select brand_id::text from brand where brand_code = 'POKEMON'", String.class);
	}

	private static MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, String json) {
		return request.contentType(MediaType.APPLICATION_JSON).content(json);
	}

	private static long now() {
		return Instant.now().getEpochSecond();
	}

	private static String suffix() {
		return UUID.randomUUID().toString().substring(0, 8);
	}

	private static String json(String body, String field) {
		Matcher matcher = Pattern.compile("\"" + field + "\":\"([^\"]+)\"").matcher(body);
		assertThat(matcher.find()).as(body).isTrue();
		return matcher.group(1);
	}
}
