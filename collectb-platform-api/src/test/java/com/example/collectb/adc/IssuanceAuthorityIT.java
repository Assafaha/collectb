package com.example.collectb.adc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Instant;
import java.util.Arrays;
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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.BrandNotActiveException;
import com.example.collectb.adc.service.IssuanceAuthorityPolicy;

/** Who may issue and cancel (A-07, D-06): cross-brand and inactive brands are refused, and nobody appoints themselves. */
@SpringBootTest(properties = "collectb.catalog.allow-development-mfa-bypass=false")
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class IssuanceAuthorityIT {

	private static final String[] ISSUER_KEYS = { "ADC:ISSUE", "ADC:READ", "ADC:CANCEL" };
	private static final String[] ADMIN_KEYS = { "ADC:READ", "ADC:CANCEL" };

	@Autowired
	private IssuanceAuthorityPolicy authority;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private MockMvc mockMvc;

	private UUID brand;
	private UUID otherBrand;

	@BeforeEach
	void twoActiveBrands() {
		brand = newBrand("ACTIVE");
		otherBrand = newBrand("ACTIVE");
	}

	@Test
	void anIssuerMayIssueAndCancelForTheirOwnBrandOnly() {
		Authentication issuer = caller("BRAND_ISSUER", brand, now(), ISSUER_KEYS);

		assertThatCode(() -> authority.requireMayIssue(brand, issuer)).doesNotThrowAnyException();
		assertThatCode(() -> authority.requireMayCancel(brand, issuer)).doesNotThrowAnyException();
		assertThatThrownBy(() -> authority.requireMayIssue(otherBrand, issuer)).isInstanceOf(AccessDeniedException.class);
		assertThatThrownBy(() -> authority.requireMayCancel(otherBrand, issuer)).isInstanceOf(AccessDeniedException.class);
	}

	@Test
	void aBrandAdminMayCancelButNotIssue() {
		Authentication admin = caller("BRAND_ADMIN", brand, now(), ADMIN_KEYS);

		assertThatCode(() -> authority.requireMayCancel(brand, admin)).doesNotThrowAnyException();
		assertThatThrownBy(() -> authority.requireMayIssue(brand, admin)).isInstanceOf(AccessDeniedException.class);
		assertThatThrownBy(() -> authority.requireMayCancel(otherBrand, admin)).isInstanceOf(AccessDeniedException.class);
	}

	@Test
	void thePermissionAloneOrTheRoleAloneIsNotEnough() {
		// an issuer elsewhere carries ADC:ISSUE, but is only an editor here
		Authentication elsewhere = caller("BRAND_EDITOR", brand, now(), ISSUER_KEYS);
		Authentication noKey = caller("BRAND_ISSUER", brand, now());

		assertThatThrownBy(() -> authority.requireMayIssue(brand, elsewhere)).isInstanceOf(AccessDeniedException.class);
		assertThatThrownBy(() -> authority.requireMayIssue(brand, noKey)).isInstanceOf(AccessDeniedException.class);
	}

	@Test
	void issueAndCancelNeedAFreshSecondFactor() {
		for (Long verifiedAt : Arrays.asList(null, now() - 3600)) {
			Authentication issuer = caller("BRAND_ISSUER", brand, verifiedAt, ISSUER_KEYS);
			assertThatThrownBy(() -> authority.requireMayIssue(brand, issuer)).isInstanceOf(AccessDeniedException.class);
			assertThatThrownBy(() -> authority.requireMayCancel(brand, issuer)).isInstanceOf(AccessDeniedException.class);
		}
	}

	@Test
	void aSuspendedBrandCannotIssueButCanStillCancel() {
		UUID suspended = newBrand("SUSPENDED");
		Authentication issuer = caller("BRAND_ISSUER", suspended, now(), ISSUER_KEYS);

		assertThatThrownBy(() -> authority.requireMayIssue(suspended, issuer)).isInstanceOf(BrandNotActiveException.class);
		assertThatCode(() -> authority.requireMayCancel(suspended, issuer)).doesNotThrowAnyException();
	}

	@Test
	void theSeededRolesCarryTheAgreedKeys() {
		assertThat(keys("BRAND_ISSUER")).containsExactlyInAnyOrder(ISSUER_KEYS);
		assertThat(keys("BRAND_ADMIN")).containsExactlyInAnyOrder(ADMIN_KEYS);
		for (String role : List.of("PLATFORM_ADMIN", "BRAND_EDITOR", "BRAND_VIEWER")) {
			assertThat(keys(role)).as(role).isEmpty();
		}
	}

	@Test
	void nobodyCanGrantTheIssuerRoleToThemselvesOnAnyPath() throws Exception {
		String self = "admin@example.com";
		UUID selfId = userId(self);
		String body = "{\"email\":\"" + self + "\",\"roleName\":\"BRAND_ISSUER\"}";

		assertThat(status(post("/api/v1/users/" + selfId + "/roles"),
				"{\"roleName\":\"BRAND_ISSUER\",\"scopeType\":\"BRAND\",\"scopeId\":\"" + brand + "\"}", selfId))
				.isEqualTo(403);
		assertThat(status(post("/api/v1/users"),
				"{\"brandId\":\"" + brand + "\",\"email\":\"" + self + "\",\"roleName\":\"BRAND_ISSUER\"}", selfId))
				.isEqualTo(403);
		assertThat(status(post("/api/v1/brands/" + brand + "/users"), body, selfId)).isEqualTo(403);
		assertThat(status(post("/api/v1/admin/brands/" + brand + "/users"), body, selfId)).isEqualTo(403);
		// the case D-06 describes: a brand admin with no platform authority
		assertThat(mockMvc.perform(post("/api/v1/brands/" + brand + "/users").contentType(MediaType.APPLICATION_JSON)
				.content(body).with(jwt().jwt(jwt -> jwt.claim("user_id", selfId.toString())
						.claim("auth_strength", "mfa_pwd").claim("mfa_at", now())
						.claim("scopes", List.of(Map.of("role", "BRAND_ADMIN", "scope_type", "BRAND", "scope_id",
								brand.toString()))))))
				.andReturn().getResponse().getStatus()).isEqualTo(403);
		assertThat(issuers(brand)).isZero();

		// control: the same grant by someone else goes through
		assertThat(status(post("/api/v1/brands/" + brand + "/users"), body, userId("breviewer1@example.com")))
				.isEqualTo(201);
		assertThat(issuers(brand)).isEqualTo(1);
	}

	private int status(MockHttpServletRequestBuilder request, String json, UUID actingUserId) throws Exception {
		return mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(json)
				.with(jwt().jwt(jwt -> jwt.claim("user_id", actingUserId.toString()).claim("auth_strength", "mfa_pwd")
						.claim("mfa_at", now()))
						.authorities(new SimpleGrantedAuthority("PLATFORM_IDENTITY:MANAGE"))))
				.andReturn().getResponse().getStatus();
	}

	private static Authentication caller(String role, UUID brandId, Long verifiedAt, String... permissions) {
		var jwt = Jwt.withTokenValue("t").header("alg", "none")
				.claim("scopes", List.of(Map.of("role", role, "scope_type", "BRAND", "scope_id", brandId.toString())));
		if (verifiedAt != null) {
			jwt.claim("auth_strength", "mfa_pwd").claim("mfa_at", verifiedAt);
		}
		else {
			jwt.claim("auth_strength", "pwd");
		}
		return new JwtAuthenticationToken(jwt.build(),
				Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toList());
	}

	private UUID newBrand(String status) {
		UUID id = UUID.randomUUID();
		String code = "a07-" + id.toString().substring(0, 8);
		jdbc.update("INSERT INTO brand (brand_id, brand_code, name, license_status, created_by_user_id) "
				+ "VALUES (?, ?, ?, ?, ?)", id, code, code, status, userId("admin@example.com"));
		return id;
	}

	private UUID userId(String email) {
		return jdbc.queryForObject("SELECT user_id FROM platform_user WHERE email = ?", UUID.class, email);
	}

	private List<String> keys(String role) {
		return jdbc.queryForList("SELECT p.permission_key FROM role_permission rp "
				+ "JOIN role r ON r.role_id = rp.role_id JOIN permission p ON p.permission_id = rp.permission_id "
				+ "WHERE r.role_name = ? AND p.resource_type = 'ADC'", String.class, role);
	}

	private int issuers(UUID brandId) {
		return jdbc.queryForObject("SELECT count(*) FROM role_assignment a JOIN role r ON r.role_id = a.role_id "
				+ "WHERE r.role_name = 'BRAND_ISSUER' AND a.scope_id = ?", Integer.class, brandId);
	}

	private static long now() {
		return Instant.now().getEpochSecond();
	}
}
