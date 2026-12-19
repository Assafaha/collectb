package com.example.collectb.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.SteppedUpAdmin;
import com.example.collectb.catalog.security.CatalogStepUpAuthorizationService;

/**
 * MFA is mandatory for catalog approve/publish/retire outside the development bypass (CAT-03). Each protected
 * operation is called with tokens that are identical to the accepted one (same user, same BRAND_ADMIN scope, same
 * authorities) except for the authentication strength, so a rejection can only be caused by missing MFA. Every
 * rejection is followed by a state check, and the operation then succeeds with an MFA token (control).
 * The startup guard is checked on the real bean wired into a Spring context.
 */
@SpringBootTest(properties = "collectb.catalog.allow-development-mfa-bypass=false")
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class CatalogMfaEnforcementIT {

	private static final String PASSWORD = "CatalogTest123!";
	private static final String HEX_HASH = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
	private static final String APPROVE_BODY = "{\"decision\":\"APPROVE\",\"comment\":null}";

	@Autowired
	private MockMvc mockMvc;

	@Test
	void approvePublishAndRetireAreRejectedWithoutMfaAndSucceedWithIt() throws Exception {
		String adminToken = login("admin@example.com", "abc123");
		String brandId = createActiveBrand(adminToken);
		User editor = newUser(adminToken, brandId, "BRAND_EDITOR");
		User reviewer = newUser(adminToken, brandId, "BRAND_ADMIN");
		String base = "/api/v1/brands/" + brandId + "/collections";

		String collectionId = jsonId(mockMvc.perform(post(base)
				.header("Authorization", "Bearer " + editor.token())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"collectionCode\":\"MFA\",\"name\":\"MFA Collection\",\"description\":null,"
						+ "\"releaseStartAt\":null,\"releaseEndAt\":null}"))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "collectionId");
		String collectionUrl = base + "/" + collectionId;
		String templateId = jsonId(mockMvc.perform(post(collectionUrl + "/templates")
				.header("Authorization", "Bearer " + editor.token())
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"templateCode":"MFA-T","displayName":"MFA Template","editionSize":10,
						 "metadataSchemaVersion":"1.0","metadataUri":"s3://brand-assets/mfa.json",
						 "metadataHash":"%s","mediaAssetId":null,"traits":{"element":"fire"}}
						""".formatted(HEX_HASH)))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "templateId");
		String templateUrl = collectionUrl + "/templates/" + templateId;

		// collection approve
		act(collectionUrl, "/submit-for-review", editor);
		Protected collectionApprove = new Protected(collectionUrl + "/review", "COLLECTION:APPROVE", APPROVE_BODY);
		assertRejectedWithoutMfa(collectionApprove, reviewer, brandId);
		assertStatus(collectionUrl, editor, "$.releaseStatus", "READY_FOR_REVIEW");
		assertAccepted(collectionApprove, reviewer, brandId);
		assertStatus(collectionUrl, editor, "$.releaseStatus", "APPROVED");

		// template approve
		act(templateUrl, "/submit-for-review", editor);
		Protected templateApprove = new Protected(templateUrl + "/review", "TEMPLATE:APPROVE", APPROVE_BODY);
		assertRejectedWithoutMfa(templateApprove, reviewer, brandId);
		assertStatus(templateUrl, editor, "$.publishStatus", "READY_FOR_REVIEW");
		assertAccepted(templateApprove, reviewer, brandId);
		assertStatus(templateUrl, editor, "$.publishStatus", "APPROVED");

		// template publish
		Protected templatePublish = new Protected(templateUrl + "/publish", "TEMPLATE:PUBLISH", null);
		assertRejectedWithoutMfa(templatePublish, reviewer, brandId);
		assertStatus(templateUrl, editor, "$.publishStatus", "APPROVED");
		assertAccepted(templatePublish, reviewer, brandId);
		assertStatus(templateUrl, editor, "$.publishStatus", "PUBLISHED");

		// collection publish
		Protected collectionPublish = new Protected(collectionUrl + "/publish", "COLLECTION:PUBLISH", null);
		assertRejectedWithoutMfa(collectionPublish, reviewer, brandId);
		assertStatus(collectionUrl, editor, "$.releaseStatus", "APPROVED");
		assertAccepted(collectionPublish, reviewer, brandId);
		assertStatus(collectionUrl, editor, "$.releaseStatus", "PUBLISHED");

		// template retire, then collection retire
		Protected templateRetire = new Protected(templateUrl + "/retire", "TEMPLATE:RETIRE", null);
		assertRejectedWithoutMfa(templateRetire, reviewer, brandId);
		assertStatus(templateUrl, editor, "$.publishStatus", "PUBLISHED");
		assertAccepted(templateRetire, reviewer, brandId);
		assertStatus(templateUrl, editor, "$.publishStatus", "RETIRED");

		Protected collectionRetire = new Protected(collectionUrl + "/retire", "COLLECTION:RETIRE", null);
		assertRejectedWithoutMfa(collectionRetire, reviewer, brandId);
		assertStatus(collectionUrl, editor, "$.releaseStatus", "PUBLISHED");
		assertAccepted(collectionRetire, reviewer, brandId);
		assertStatus(collectionUrl, editor, "$.releaseStatus", "RETIRED");
	}

	@Test
	void startupFailsWhenTheBypassIsEnabledOutsideDevelopmentOrInProduction() {
		for (String profiles : List.of("", "prod", "production", "development,prod", "development,production")) {
			new ApplicationContextRunner()
					.withUserConfiguration(CatalogStepUpAuthorizationService.class)
					.withPropertyValues("collectb.catalog.allow-development-mfa-bypass=true",
							"spring.profiles.active=" + profiles)
					.run(context -> {
						assertThat(context).as("profiles '%s'", profiles).hasFailed();
						assertThat(context.getStartupFailure()).rootCause()
								.hasMessageContaining("never Production");
					});
		}
		// control: the development profile alone is the only place the bypass starts
		new ApplicationContextRunner()
				.withUserConfiguration(CatalogStepUpAuthorizationService.class)
				.withPropertyValues("collectb.catalog.allow-development-mfa-bypass=true",
						"spring.profiles.active=development")
				.run(context -> assertThat(context).hasNotFailed());
		// and without the bypass, MFA stays required in production
		new ApplicationContextRunner()
				.withUserConfiguration(CatalogStepUpAuthorizationService.class)
				.withPropertyValues("spring.profiles.active=production")
				.run(context -> assertThat(context.getBean(CatalogStepUpAuthorizationService.class).isMfaRequired())
						.isTrue());
	}

	// ---- protected operation checks -----------------------------------------------------------------------

	private record Protected(String url, String authority, String body) {
	}

	private record User(String email, String token, String userId) {
	}

	/** Password-only login token, password-strength JWT, and JWT without auth_strength are all refused (403). */
	private void assertRejectedWithoutMfa(Protected op, User reviewer, String brandId) throws Exception {
		mockMvc.perform(request(op).header("Authorization", "Bearer " + reviewer.token()))
				.andExpect(status().isForbidden());
		mockMvc.perform(request(op).with(token(reviewer, brandId, "pwd", op.authority())))
				.andExpect(status().isForbidden());
		mockMvc.perform(request(op).with(token(reviewer, brandId, null, op.authority())))
				.andExpect(status().isForbidden());
	}

	private void assertAccepted(Protected op, User reviewer, String brandId) throws Exception {
		mockMvc.perform(request(op).with(token(reviewer, brandId, "mfa", op.authority())))
				.andExpect(status().isOk());
	}

	private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request(Protected op) {
		var builder = post(op.url());
		if (op.body() != null) {
			builder.contentType(MediaType.APPLICATION_JSON).content(op.body());
		}
		return builder;
	}

	private void act(String url, String action, User user) throws Exception {
		mockMvc.perform(post(url + action).header("Authorization", "Bearer " + user.token()))
				.andExpect(status().isOk());
	}

	private void assertStatus(String url, User user, String path, String expected) throws Exception {
		mockMvc.perform(get(url).header("Authorization", "Bearer " + user.token()))
				.andExpect(status().isOk()).andExpect(jsonPath(path).value(expected));
	}

	/** BRAND_ADMIN token for the brand with the given authentication strength (null = claim absent). */
	private RequestPostProcessor token(User user, String brandId, String authStrength, String authority) {
		GrantedAuthority[] authorities = Arrays.stream(new String[] {authority})
				.map(SimpleGrantedAuthority::new).toArray(GrantedAuthority[]::new);
		return jwt().jwt(jwt -> {
			jwt.subject(user.email()).claim("user_id", user.userId())
					.claim("scopes", List.of(Map.of("role", "BRAND_ADMIN", "scope_type", "BRAND", "scope_id", brandId)));
			if (authStrength != null) {
				jwt.claim("auth_strength", authStrength).claim("mfa_at", java.time.Instant.now().getEpochSecond());
			}
		}).authorities(authorities);
	}

	// ---- users, brands, auth ------------------------------------------------------------------------------

	private String createActiveBrand(String adminToken) throws Exception {
		String code = "mfa-" + UUID.randomUUID().toString().substring(0, 8);
		String response = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
						.post("/api/v1/brands")
						.header("Authorization", "Bearer " + adminToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"brandCode":"%s","name":"%s","description":"MFA enforcement test"}
								""".formatted(code, code)))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		String brandId = jsonId(response, "brandId");
		mockMvc.perform(patch("/api/v1/admin/brands/" + brandId + "/license-status")
						.with(SteppedUpAdmin.of(adminToken))
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"licenseStatus\":\"ACTIVE\"}"))
				.andExpect(status().isOk());
		return brandId;
	}

	private User newUser(String adminToken, String brandId, String roleName) throws Exception {
		String email = "mfa-" + roleName.toLowerCase() + "-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"email":"%s","displayName":"MFA Test User","password":"%s"}
								""".formatted(email, PASSWORD)))
				.andExpect(status().isCreated());
		mockMvc.perform(post("/api/v1/admin/brands/" + brandId + "/users")
						.with(SteppedUpAdmin.of(adminToken))
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"email":"%s","roleName":"%s"}
								""".formatted(email, roleName)))
				.andExpect(status().isCreated());
		String token = login(email, PASSWORD);
		String me = mockMvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + token))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		return new User(email, token, jsonId(me, "userId"));
	}

	private String login(String email, String password) throws Exception {
		String response = mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"email":"%s","password":"%s"}
								""".formatted(email, password)))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return response.split("\"accessToken\":\"")[1].split("\"")[0];
	}

	private static String jsonId(String json, String property) {
		return json.split("\"" + property + "\":\"")[1].split("\"")[0];
	}
}
