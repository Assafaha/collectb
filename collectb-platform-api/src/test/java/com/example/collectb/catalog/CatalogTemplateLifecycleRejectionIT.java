package com.example.collectb.catalog;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.SteppedUpAdmin;

/**
 * Rejection paths of the template lifecycle DRAFT -> READY_FOR_REVIEW -> APPROVED -> PUBLISHED -> RETIRED
 * (CAT-01). Every illegal transition must be refused with the documented status and leave the template unchanged.
 * Illegal state transitions are 409 (IllegalStateException), self-review is 403 (AccessDeniedException).
 */
@SpringBootTest(properties = "collectb.catalog.allow-development-mfa-bypass=false")
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class CatalogTemplateLifecycleRejectionIT {

	private static final String PASSWORD = "CatalogTest123!";
	private static final String HEX_HASH = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
	private static final String DISPLAY_NAME = "Charizard Holographic";

	@Autowired
	private MockMvc mockMvc;

	@Test
	void reviewingATemplateThatWasNeverSubmittedIsRejected() throws Exception {
		Fixture f = fixtureWithApprovedCollection();

		approveTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isConflict());

		assertTemplate(f, f.templateId(), "DRAFT");
	}

	@Test
	void publishingATemplateBeforeItIsApprovedIsRejected() throws Exception {
		Fixture f = fixtureWithApprovedCollection();

		publishTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isConflict());
		assertTemplate(f, f.templateId(), "DRAFT");

		submitTemplate(f, f.templateId()).andExpect(status().isOk());
		publishTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isConflict());
		assertTemplate(f, f.templateId(), "READY_FOR_REVIEW");
	}

	@Test
	void approvedAndPublishedTemplatesCannotBeEditedDeletedOrResubmitted() throws Exception {
		Fixture f = fixtureWithApprovedCollection();
		submitTemplate(f, f.templateId()).andExpect(status().isOk());
		approveTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isOk())
				.andExpect(jsonPath("$.publishStatus").value("APPROVED"));

		rejectEditDeleteAndResubmit(f);
		assertTemplate(f, f.templateId(), "APPROVED");

		publishTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isOk())
				.andExpect(jsonPath("$.publishStatus").value("PUBLISHED"));

		rejectEditDeleteAndResubmit(f);
		assertTemplate(f, f.templateId(), "PUBLISHED");
	}

	@Test
	void withdrawingFromReviewIsOnlyPossibleWhileReadyForReview() throws Exception {
		Fixture f = fixtureWithApprovedCollection();

		withdrawTemplate(f, f.templateId()).andExpect(status().isConflict());
		assertTemplate(f, f.templateId(), "DRAFT");

		submitTemplate(f, f.templateId()).andExpect(status().isOk());
		approveTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isOk());

		withdrawTemplate(f, f.templateId()).andExpect(status().isConflict());
		assertTemplate(f, f.templateId(), "APPROVED");
	}

	@Test
	void onlyAPublishedTemplateCanBeRetired() throws Exception {
		Fixture f = fixtureWithApprovedCollection();

		retireTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isConflict());
		assertTemplate(f, f.templateId(), "DRAFT");

		submitTemplate(f, f.templateId()).andExpect(status().isOk());
		retireTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isConflict());
		assertTemplate(f, f.templateId(), "READY_FOR_REVIEW");

		approveTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isOk());
		retireTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isConflict());
		assertTemplate(f, f.templateId(), "APPROVED");

		publishTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isOk());
		retireTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isOk())
				.andExpect(jsonPath("$.publishStatus").value("RETIRED"));
		retireTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isConflict());
		publishTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isConflict());
		assertTemplate(f, f.templateId(), "RETIRED");
	}

	@Test
	void theAuthorCannotApproveTheirOwnTemplate() throws Exception {
		Fixture f = fixtureWithApprovedCollection();
		// the reviewer (BRAND_ADMIN) authors a second template in the already approved collection
		String ownTemplateId = createTemplate(f.brandId(), f.collectionId(), f.reviewer().token(), "OWN-TEMPLATE");
		submitTemplateAs(f, f.reviewer().token(), ownTemplateId).andExpect(status().isOk());

		approveTemplate(f, f.reviewer(), ownTemplateId).andExpect(status().isForbidden());
		assertTemplate(f, ownTemplateId, "READY_FOR_REVIEW");

		// control: an independent BRAND_ADMIN may approve the very same template
		User independent = newUser(f.adminToken(), f.brandId(), "BRAND_ADMIN");
		approveTemplate(f, independent, ownTemplateId).andExpect(status().isOk())
				.andExpect(jsonPath("$.publishStatus").value("APPROVED"));
	}

	@Test
	void theLastEditorCannotApproveTheTemplateTheyEdited() throws Exception {
		Fixture f = fixtureWithApprovedCollection();
		// the editor created the template; the reviewer (BRAND_ADMIN) then edits it and becomes the last editor
		mockMvc.perform(patch(templateUrl(f, f.templateId()))
						.header("Authorization", "Bearer " + f.reviewer().token())
						.contentType(MediaType.APPLICATION_JSON)
						.content(templateBody("CHARIZARD-HOLO", DISPLAY_NAME)))
				.andExpect(status().isOk());
		submitTemplate(f, f.templateId()).andExpect(status().isOk());

		approveTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isForbidden());
		assertTemplate(f, f.templateId(), "READY_FOR_REVIEW");

		// control: an independent BRAND_ADMIN may approve the very same template
		User independent = newUser(f.adminToken(), f.brandId(), "BRAND_ADMIN");
		approveTemplate(f, independent, f.templateId()).andExpect(status().isOk())
				.andExpect(jsonPath("$.publishStatus").value("APPROVED"));
	}

	@Test
	void aTemplateCannotBeSubmittedOrApprovedTwice() throws Exception {
		Fixture f = fixtureWithApprovedCollection();

		submitTemplate(f, f.templateId()).andExpect(status().isOk());
		submitTemplate(f, f.templateId()).andExpect(status().isConflict());
		assertTemplate(f, f.templateId(), "READY_FOR_REVIEW");

		approveTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isOk());
		approveTemplate(f, f.reviewer(), f.templateId()).andExpect(status().isConflict());
		assertTemplate(f, f.templateId(), "APPROVED");
	}

	private void rejectEditDeleteAndResubmit(Fixture f) throws Exception {
		mockMvc.perform(patch(templateUrl(f, f.templateId()))
						.header("Authorization", "Bearer " + f.editor().token())
						.contentType(MediaType.APPLICATION_JSON)
						.content(templateBody("CHARIZARD-HOLO", "Renamed after approval")))
				.andExpect(status().isConflict());
		mockMvc.perform(delete(templateUrl(f, f.templateId()))
						.header("Authorization", "Bearer " + f.editor().token()))
				.andExpect(status().isConflict());
		submitTemplate(f, f.templateId()).andExpect(status().isConflict());
	}

	// ---- fixture ------------------------------------------------------------------------------------------

	private record User(String email, String token, String userId) {
	}

	private record Fixture(String adminToken, String brandId, String collectionId, User editor, User reviewer,
			String templateId) {
	}

	/** Brand with an APPROVED collection holding one DRAFT template; editor authors, reviewer is a BRAND_ADMIN. */
	private Fixture fixtureWithApprovedCollection() throws Exception {
		String adminToken = login("admin@example.com", "abc123");
		String brandId = createActiveBrand(adminToken);
		User editor = newUser(adminToken, brandId, "BRAND_EDITOR");
		User reviewer = newUser(adminToken, brandId, "BRAND_ADMIN");

		String collectionResponse = mockMvc.perform(post("/api/v1/brands/" + brandId + "/collections")
						.header("Authorization", "Bearer " + editor.token())
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"collectionCode":"GENESIS","name":"Digital Genesis",
								 "description":"Lifecycle rejection test","releaseStartAt":null,"releaseEndAt":null}
								"""))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		String collectionId = jsonId(collectionResponse, "collectionId");
		String templateId = createTemplate(brandId, collectionId, editor.token(), "CHARIZARD-HOLO");

		mockMvc.perform(post("/api/v1/brands/" + brandId + "/collections/" + collectionId + "/submit-for-review")
						.header("Authorization", "Bearer " + editor.token()))
				.andExpect(status().isOk());
		mockMvc.perform(post("/api/v1/brands/" + brandId + "/collections/" + collectionId + "/review")
						.with(stepUp(reviewer, brandId, "COLLECTION:APPROVE"))
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"decision\":\"APPROVE\",\"comment\":null}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.releaseStatus").value("APPROVED"));
		return new Fixture(adminToken, brandId, collectionId, editor, reviewer, templateId);
	}

	private String createTemplate(String brandId, String collectionId, String token, String code) throws Exception {
		String response = mockMvc.perform(post("/api/v1/brands/" + brandId + "/collections/" + collectionId
						+ "/templates")
						.header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON)
						.content(templateBody(code, DISPLAY_NAME)))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.publishStatus").value("DRAFT"))
				.andReturn().getResponse().getContentAsString();
		return jsonId(response, "templateId");
	}

	private static String templateBody(String code, String displayName) {
		return """
				{"templateCode":"%s","displayName":"%s","editionSize":1000,
				 "metadataSchemaVersion":"1.0","metadataUri":"s3://brand-assets/charizard.json",
				 "metadataHash":"%s","mediaAssetId":null,"traits":{"element":"fire"}}
				""".formatted(code, displayName, HEX_HASH);
	}

	// ---- template operations ------------------------------------------------------------------------------

	private String templateUrl(Fixture f, String templateId) {
		return "/api/v1/brands/" + f.brandId() + "/collections/" + f.collectionId() + "/templates/" + templateId;
	}

	private ResultActions submitTemplate(Fixture f, String templateId)
			throws Exception {
		return submitTemplateAs(f, f.editor().token(), templateId);
	}

	private ResultActions submitTemplateAs(Fixture f, String token,
			String templateId) throws Exception {
		return mockMvc.perform(post(templateUrl(f, templateId) + "/submit-for-review")
				.header("Authorization", "Bearer " + token));
	}

	private ResultActions withdrawTemplate(Fixture f, String templateId)
			throws Exception {
		return mockMvc.perform(post(templateUrl(f, templateId) + "/withdraw-from-review")
				.header("Authorization", "Bearer " + f.editor().token()));
	}

	private ResultActions approveTemplate(Fixture f, User reviewer,
			String templateId) throws Exception {
		return mockMvc.perform(post(templateUrl(f, templateId) + "/review")
				.with(stepUp(reviewer, f.brandId(), "TEMPLATE:APPROVE"))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"decision\":\"APPROVE\",\"comment\":null}"));
	}

	private ResultActions publishTemplate(Fixture f, User reviewer,
			String templateId) throws Exception {
		return mockMvc.perform(post(templateUrl(f, templateId) + "/publish")
				.with(stepUp(reviewer, f.brandId(), "TEMPLATE:PUBLISH")));
	}

	private ResultActions retireTemplate(Fixture f, User reviewer,
			String templateId) throws Exception {
		return mockMvc.perform(post(templateUrl(f, templateId) + "/retire")
				.with(stepUp(reviewer, f.brandId(), "TEMPLATE:RETIRE")));
	}

	/**
	 * The template keeps the expected status and its original name, i.e. the rejected call changed nothing. Before
	 * approval no reviewer data may be recorded either (a rejected review must not leave a reviewer behind).
	 */
	private void assertTemplate(Fixture f, String templateId, String expectedStatus) throws Exception {
		ResultActions result = mockMvc.perform(get(templateUrl(f, templateId))
						.header("Authorization", "Bearer " + f.editor().token()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.publishStatus").value(expectedStatus))
				.andExpect(jsonPath("$.displayName").value(DISPLAY_NAME));
		if (expectedStatus.equals("DRAFT") || expectedStatus.equals("READY_FOR_REVIEW")) {
			result.andExpect(jsonPath("$.reviewedByUserId").doesNotExist())
					.andExpect(jsonPath("$.reviewedAt").doesNotExist());
		}
	}

	// ---- users, brands, auth ------------------------------------------------------------------------------

	private String createActiveBrand(String adminToken) throws Exception {
		String code = "tmpl-" + UUID.randomUUID().toString().substring(0, 8);
		String response = mockMvc.perform(post("/api/v1/brands")
						.header("Authorization", "Bearer " + adminToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"brandCode":"%s","name":"%s","description":"Template lifecycle rejection test"}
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
		String email = "tmpl-" + roleName.toLowerCase() + "-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"email":"%s","displayName":"Template Test User","password":"%s"}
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
		return new User(email, token, userId(token));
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

	private String userId(String accessToken) throws Exception {
		String response = mockMvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + accessToken))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return jsonId(response, "userId");
	}

	/** A BRAND_ADMIN token that carries MFA strength, as the catalog review/publish/retire operations require. */
	private RequestPostProcessor stepUp(User user, String brandId, String... authorities) {
		GrantedAuthority[] grantedAuthorities = Arrays.stream(authorities)
				.map(SimpleGrantedAuthority::new)
				.toArray(GrantedAuthority[]::new);
		return jwt().jwt(token -> token
				.subject(user.email())
				.claim("user_id", user.userId())
				.claim("auth_strength", "mfa").claim("mfa_at", java.time.Instant.now().getEpochSecond())
				.claim("scopes", List.of(Map.of(
						"role", "BRAND_ADMIN",
						"scope_type", "BRAND",
						"scope_id", brandId))))
				.authorities(grantedAuthorities);
	}

	private static String jsonId(String json, String property) {
		return json.split("\"" + property + "\":\"")[1].split("\"")[0];
	}
}
