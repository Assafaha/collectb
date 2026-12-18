package com.example.collectb.catalog;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
 * Rejection paths of the collection lifecycle DRAFT -> READY_FOR_REVIEW -> APPROVED -> PUBLISHED -> RETIRED and of
 * brand scoping (CAT-02). Illegal state transitions are 409 (IllegalStateException), self-review and cross-brand
 * access are 403, a collection id looked up under the wrong brand is 404. A rejected call must leave the
 * collection unchanged and must not leak another brand's data.
 */
@SpringBootTest(properties = "collectb.catalog.allow-development-mfa-bypass=false")
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class CatalogCollectionLifecycleRejectionIT {

	private static final String PASSWORD = "CatalogTest123!";
	private static final String HEX_HASH = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
	private static final String COLLECTION_NAME = "Digital Genesis";
	private static final String RENAMED = "Renamed after the fact";

	@Autowired
	private MockMvc mockMvc;

	@Test
	void reviewingACollectionThatWasNeverSubmittedIsRejected() throws Exception {
		Brand b = newBrand();
		String collectionId = createCollection(b, b.editor().token(), "GENESIS");

		approveCollection(b, b.reviewer(), collectionId).andExpect(status().isConflict());

		assertCollection(b, collectionId, "DRAFT");
	}

	@Test
	void publishingBeforeApprovalIsRejected() throws Exception {
		Brand b = newBrand();
		String collectionId = createCollection(b, b.editor().token(), "GENESIS");

		publishCollection(b, b.reviewer(), collectionId).andExpect(status().isConflict());
		assertCollection(b, collectionId, "DRAFT");

		submitCollection(b, collectionId).andExpect(status().isOk());
		publishCollection(b, b.reviewer(), collectionId).andExpect(status().isConflict());
		assertCollection(b, collectionId, "READY_FOR_REVIEW");
	}

	@Test
	void anApprovedCollectionCannotBePublishedWithoutAPublishedTemplate() throws Exception {
		Brand b = newBrand();
		String emptyId = createCollection(b, b.editor().token(), "EMPTY");
		submitCollection(b, emptyId).andExpect(status().isOk());
		approveCollection(b, b.reviewer(), emptyId).andExpect(status().isOk());

		// APPROVED passes the status check, so the 409 must come from the missing published template
		publishCollection(b, b.reviewer(), emptyId).andExpect(status().isConflict())
				.andExpect(content().string(containsString("published template")));
		assertCollection(b, emptyId, "APPROVED");

		String collectionId = createCollection(b, b.editor().token(), "WITH-TEMPLATE");
		String templateId = createTemplate(b, collectionId, b.editor().token(), "CHARIZARD-HOLO");
		submitCollection(b, collectionId).andExpect(status().isOk());
		approveCollection(b, b.reviewer(), collectionId).andExpect(status().isOk());
		submitTemplate(b, collectionId, templateId).andExpect(status().isOk());
		reviewTemplate(b, b.reviewer(), collectionId, templateId).andExpect(status().isOk());

		// an APPROVED (not yet PUBLISHED) template does not count either
		publishCollection(b, b.reviewer(), collectionId).andExpect(status().isConflict())
				.andExpect(content().string(containsString("published template")));
		assertCollection(b, collectionId, "APPROVED");

		// control: once a template is published the same call succeeds
		publishTemplate(b, b.reviewer(), collectionId, templateId).andExpect(status().isOk());
		publishCollection(b, b.reviewer(), collectionId).andExpect(status().isOk())
				.andExpect(jsonPath("$.releaseStatus").value("PUBLISHED"));
	}

	@Test
	void aCollectionCannotBeEditedOnceItLeavesDraft() throws Exception {
		Brand b = newBrand();
		String collectionId = createCollection(b, b.editor().token(), "GENESIS");
		String templateId = createTemplate(b, collectionId, b.editor().token(), "CHARIZARD-HOLO");

		submitCollection(b, collectionId).andExpect(status().isOk());
		updateCollection(b, collectionId, "GENESIS", RENAMED).andExpect(status().isConflict());
		assertCollection(b, collectionId, "READY_FOR_REVIEW");

		approveCollection(b, b.reviewer(), collectionId).andExpect(status().isOk());
		updateCollection(b, collectionId, "GENESIS", RENAMED).andExpect(status().isConflict());
		assertCollection(b, collectionId, "APPROVED");

		submitTemplate(b, collectionId, templateId).andExpect(status().isOk());
		reviewTemplate(b, b.reviewer(), collectionId, templateId).andExpect(status().isOk());
		publishTemplate(b, b.reviewer(), collectionId, templateId).andExpect(status().isOk());
		publishCollection(b, b.reviewer(), collectionId).andExpect(status().isOk());

		updateCollection(b, collectionId, "GENESIS", RENAMED).andExpect(status().isConflict());
		assertCollection(b, collectionId, "PUBLISHED");

		// templates can no longer be added to a published collection
		mockMvc.perform(post(collectionUrl(b, collectionId) + "/templates")
						.header("Authorization", "Bearer " + b.editor().token())
						.contentType(MediaType.APPLICATION_JSON)
						.content(templateBody("LATE-TEMPLATE")))
				.andExpect(status().isConflict());
	}

	@Test
	void onlyAnEmptyDraftCollectionCanBeDeleted() throws Exception {
		Brand b = newBrand();

		String submitted = createCollection(b, b.editor().token(), "SUBMITTED");
		submitCollection(b, submitted).andExpect(status().isOk());
		deleteCollection(b, submitted).andExpect(status().isConflict());
		assertCollection(b, submitted, "READY_FOR_REVIEW");

		approveCollection(b, b.reviewer(), submitted).andExpect(status().isOk());
		deleteCollection(b, submitted).andExpect(status().isConflict());
		assertCollection(b, submitted, "APPROVED");

		// a DRAFT collection that still holds a template is refused for that specific reason
		String withTemplate = createCollection(b, b.editor().token(), "HAS-TEMPLATE");
		createTemplate(b, withTemplate, b.editor().token(), "CHARIZARD-HOLO");
		deleteCollection(b, withTemplate).andExpect(status().isConflict())
				.andExpect(content().string(containsString("cannot be deleted")));
		assertCollection(b, withTemplate, "DRAFT");

		// control: an empty DRAFT collection is deleted
		String empty = createCollection(b, b.editor().token(), "EMPTY");
		deleteCollection(b, empty).andExpect(status().isNoContent());
		mockMvc.perform(get(collectionUrl(b, empty)).header("Authorization", "Bearer " + b.editor().token()))
				.andExpect(status().isNotFound());
	}

	@Test
	void aBrandEditorCannotDeleteACollectionButABrandAdminCan() throws Exception {
		Brand b = newBrand();
		String collectionId = createCollection(b, b.editor().token(), "GENESIS");

		mockMvc.perform(delete(collectionUrl(b, collectionId)).header("Authorization", "Bearer " + b.editor().token()))
				.andExpect(status().isForbidden());
		assertCollection(b, collectionId, "DRAFT");

		// control: the BRAND_ADMIN holds COLLECTION:DELETE
		deleteCollection(b, collectionId).andExpect(status().isNoContent());
	}

	@Test
	void withdrawingFromReviewIsOnlyPossibleWhileReadyForReview() throws Exception {
		Brand b = newBrand();
		String collectionId = createCollection(b, b.editor().token(), "GENESIS");

		withdrawCollection(b, collectionId).andExpect(status().isConflict());
		assertCollection(b, collectionId, "DRAFT");

		submitCollection(b, collectionId).andExpect(status().isOk());
		approveCollection(b, b.reviewer(), collectionId).andExpect(status().isOk());
		withdrawCollection(b, collectionId).andExpect(status().isConflict());
		assertCollection(b, collectionId, "APPROVED");
	}

	@Test
	void onlyAPublishedCollectionCanBeRetired() throws Exception {
		Brand b = newBrand();
		String collectionId = createCollection(b, b.editor().token(), "GENESIS");
		String templateId = createTemplate(b, collectionId, b.editor().token(), "CHARIZARD-HOLO");

		retireCollection(b, b.reviewer(), collectionId).andExpect(status().isConflict());
		assertCollection(b, collectionId, "DRAFT");

		submitCollection(b, collectionId).andExpect(status().isOk());
		retireCollection(b, b.reviewer(), collectionId).andExpect(status().isConflict());
		assertCollection(b, collectionId, "READY_FOR_REVIEW");

		approveCollection(b, b.reviewer(), collectionId).andExpect(status().isOk());
		retireCollection(b, b.reviewer(), collectionId).andExpect(status().isConflict());
		assertCollection(b, collectionId, "APPROVED");

		submitTemplate(b, collectionId, templateId).andExpect(status().isOk());
		reviewTemplate(b, b.reviewer(), collectionId, templateId).andExpect(status().isOk());
		publishTemplate(b, b.reviewer(), collectionId, templateId).andExpect(status().isOk());
		publishCollection(b, b.reviewer(), collectionId).andExpect(status().isOk());
		retireCollection(b, b.reviewer(), collectionId).andExpect(status().isOk())
				.andExpect(jsonPath("$.releaseStatus").value("RETIRED"));

		retireCollection(b, b.reviewer(), collectionId).andExpect(status().isConflict());
		publishCollection(b, b.reviewer(), collectionId).andExpect(status().isConflict());
		assertCollection(b, collectionId, "RETIRED");
	}

	@Test
	void theAuthorCannotApproveTheirOwnCollection() throws Exception {
		Brand b = newBrand();
		// the reviewer (BRAND_ADMIN) authors and submits the collection themselves
		String collectionId = createCollection(b, b.reviewer().token(), "OWN-COLLECTION");
		mockMvc.perform(post(collectionUrl(b, collectionId) + "/submit-for-review")
						.header("Authorization", "Bearer " + b.reviewer().token()))
				.andExpect(status().isOk());

		approveCollection(b, b.reviewer(), collectionId).andExpect(status().isForbidden());
		assertCollection(b, collectionId, "READY_FOR_REVIEW");

		// control: an independent BRAND_ADMIN may approve the very same collection
		User independent = newUser(b.adminToken(), b.brandId(), "BRAND_ADMIN");
		approveCollection(b, independent, collectionId).andExpect(status().isOk())
				.andExpect(jsonPath("$.releaseStatus").value("APPROVED"));
	}

	@Test
	void theLastEditorCannotApproveTheCollectionTheyEdited() throws Exception {
		Brand b = newBrand();
		String collectionId = createCollection(b, b.editor().token(), "GENESIS");
		// the reviewer (BRAND_ADMIN) edits the editor's draft and becomes the last editor
		mockMvc.perform(patch(collectionUrl(b, collectionId))
						.header("Authorization", "Bearer " + b.reviewer().token())
						.contentType(MediaType.APPLICATION_JSON)
						.content(collectionBody("GENESIS", COLLECTION_NAME)))
				.andExpect(status().isOk());
		submitCollection(b, collectionId).andExpect(status().isOk());

		approveCollection(b, b.reviewer(), collectionId).andExpect(status().isForbidden());
		assertCollection(b, collectionId, "READY_FOR_REVIEW");

		User independent = newUser(b.adminToken(), b.brandId(), "BRAND_ADMIN");
		approveCollection(b, independent, collectionId).andExpect(status().isOk())
				.andExpect(jsonPath("$.releaseStatus").value("APPROVED"));
	}

	@Test
	void anotherBrandsCollectionIsNeitherReadableNorChangeable() throws Exception {
		Brand a = newBrand();
		Brand other = newBrand();
		String secretName = "Brand B Confidential " + UUID.randomUUID();
		String otherCollectionId = createCollection(other, other.editor().token(), "SECRET", secretName);
		// READY_FOR_REVIEW: every state-changing call below would succeed or give 409 if the scope check were missing
		submitCollection(other, otherCollectionId).andExpect(status().isOk());

		// brand A's users address brand B's URL space: the brand scope check rejects them first (403)
		String url = collectionUrl(other, otherCollectionId);
		String token = a.editor().token();
		expectForbiddenWithoutLeak(get("/api/v1/brands/" + other.brandId() + "/collections")
				.header("Authorization", "Bearer " + token), secretName);
		expectForbiddenWithoutLeak(get(url).header("Authorization", "Bearer " + token), secretName);
		expectForbiddenWithoutLeak(patch(url).header("Authorization", "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON).content(collectionBody("SECRET", RENAMED)), secretName);
		expectForbiddenWithoutLeak(delete(url)
				.with(stepUp(a.reviewer(), a.brandId(), "COLLECTION:DELETE")), secretName);
		expectForbiddenWithoutLeak(post(url + "/submit-for-review").header("Authorization", "Bearer " + token),
				secretName);
		expectForbiddenWithoutLeak(post(url + "/withdraw-from-review").header("Authorization", "Bearer " + token),
				secretName);
		expectForbiddenWithoutLeak(post(url + "/review")
				.with(stepUp(a.reviewer(), a.brandId(), "COLLECTION:APPROVE"))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"decision\":\"APPROVE\",\"comment\":null}"), secretName);
		expectForbiddenWithoutLeak(post(url + "/publish")
				.with(stepUp(a.reviewer(), a.brandId(), "COLLECTION:PUBLISH")), secretName);
		expectForbiddenWithoutLeak(post(url + "/retire")
				.with(stepUp(a.reviewer(), a.brandId(), "COLLECTION:RETIRE")), secretName);

		// the same collection id under brand A's own URL space is simply not found, and says nothing about it
		String ownUrl = "/api/v1/brands/" + a.brandId() + "/collections/" + otherCollectionId;
		mockMvc.perform(get(ownUrl).header("Authorization", "Bearer " + token))
				.andExpect(status().isNotFound()).andExpect(content().string(not(containsString(secretName))));
		mockMvc.perform(patch(ownUrl).header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON).content(collectionBody("SECRET", RENAMED)))
				.andExpect(status().isNotFound()).andExpect(content().string(not(containsString(secretName))));
		mockMvc.perform(delete(ownUrl).with(stepUp(a.reviewer(), a.brandId(), "COLLECTION:DELETE")))
				.andExpect(status().isNotFound());
		mockMvc.perform(get("/api/v1/brands/" + a.brandId() + "/collections")
						.header("Authorization", "Bearer " + token))
				.andExpect(status().isOk())
				.andExpect(content().string(not(containsString(secretName))))
				.andExpect(content().string(not(containsString(otherCollectionId))));

		// nothing happened to brand B's collection
		mockMvc.perform(get(url).header("Authorization", "Bearer " + other.editor().token()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.releaseStatus").value("READY_FOR_REVIEW"))
				.andExpect(jsonPath("$.name").value(secretName));
	}

	private void expectForbiddenWithoutLeak(org.springframework.test.web.servlet.RequestBuilder request,
			String secretName) throws Exception {
		mockMvc.perform(request).andExpect(status().isForbidden())
				.andExpect(content().string(not(containsString(secretName))));
	}

	// ---- fixture ------------------------------------------------------------------------------------------

	private record User(String email, String token, String userId) {
	}

	private record Brand(String adminToken, String brandId, User editor, User reviewer) {
	}

	/** An ACTIVE brand with a BRAND_EDITOR (author) and a BRAND_ADMIN (reviewer). */
	private Brand newBrand() throws Exception {
		String adminToken = login("admin@example.com", "abc123");
		String brandId = createActiveBrand(adminToken);
		return new Brand(adminToken, brandId, newUser(adminToken, brandId, "BRAND_EDITOR"),
				newUser(adminToken, brandId, "BRAND_ADMIN"));
	}

	private String createCollection(Brand b, String token, String code) throws Exception {
		return createCollection(b, token, code, COLLECTION_NAME);
	}

	private String createCollection(Brand b, String token, String code, String name) throws Exception {
		String response = mockMvc.perform(post("/api/v1/brands/" + b.brandId() + "/collections")
						.header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON)
						.content(collectionBody(code, name)))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.releaseStatus").value("DRAFT"))
				.andReturn().getResponse().getContentAsString();
		return jsonId(response, "collectionId");
	}

	private String createTemplate(Brand b, String collectionId, String token, String code) throws Exception {
		String response = mockMvc.perform(post(collectionUrl(b, collectionId) + "/templates")
						.header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON)
						.content(templateBody(code)))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		return jsonId(response, "templateId");
	}

	private static String collectionBody(String code, String name) {
		return """
				{"collectionCode":"%s","name":"%s","description":"Collection lifecycle rejection test",
				 "releaseStartAt":null,"releaseEndAt":null}
				""".formatted(code, name);
	}

	private static String templateBody(String code) {
		return """
				{"templateCode":"%s","displayName":"Charizard Holographic","editionSize":1000,
				 "metadataSchemaVersion":"1.0","metadataUri":"s3://brand-assets/charizard.json",
				 "metadataHash":"%s","mediaAssetId":null,"traits":{"element":"fire"}}
				""".formatted(code, HEX_HASH);
	}

	// ---- collection and template operations ---------------------------------------------------------------

	private static String collectionUrl(Brand b, String collectionId) {
		return "/api/v1/brands/" + b.brandId() + "/collections/" + collectionId;
	}

	private ResultActions submitCollection(Brand b, String collectionId) throws Exception {
		return mockMvc.perform(post(collectionUrl(b, collectionId) + "/submit-for-review")
				.header("Authorization", "Bearer " + b.editor().token()));
	}

	private ResultActions withdrawCollection(Brand b, String collectionId) throws Exception {
		return mockMvc.perform(post(collectionUrl(b, collectionId) + "/withdraw-from-review")
				.header("Authorization", "Bearer " + b.editor().token()));
	}

	private ResultActions updateCollection(Brand b, String collectionId, String code, String name) throws Exception {
		return mockMvc.perform(patch(collectionUrl(b, collectionId))
				.header("Authorization", "Bearer " + b.editor().token())
				.contentType(MediaType.APPLICATION_JSON)
				.content(collectionBody(code, name)));
	}

	private ResultActions deleteCollection(Brand b, String collectionId) throws Exception {
		// only BRAND_ADMIN holds COLLECTION:DELETE (the editor gets 403, see aBrandEditorCannotDeleteACollectionButABrandAdminCan)
		return mockMvc.perform(delete(collectionUrl(b, collectionId))
				.header("Authorization", "Bearer " + b.reviewer().token()));
	}

	private ResultActions approveCollection(Brand b, User reviewer, String collectionId) throws Exception {
		return mockMvc.perform(post(collectionUrl(b, collectionId) + "/review")
				.with(stepUp(reviewer, b.brandId(), "COLLECTION:APPROVE"))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"decision\":\"APPROVE\",\"comment\":null}"));
	}

	private ResultActions publishCollection(Brand b, User reviewer, String collectionId) throws Exception {
		return mockMvc.perform(post(collectionUrl(b, collectionId) + "/publish")
				.with(stepUp(reviewer, b.brandId(), "COLLECTION:PUBLISH")));
	}

	private ResultActions retireCollection(Brand b, User reviewer, String collectionId) throws Exception {
		return mockMvc.perform(post(collectionUrl(b, collectionId) + "/retire")
				.with(stepUp(reviewer, b.brandId(), "COLLECTION:RETIRE")));
	}

	private ResultActions submitTemplate(Brand b, String collectionId, String templateId) throws Exception {
		return mockMvc.perform(post(collectionUrl(b, collectionId) + "/templates/" + templateId
				+ "/submit-for-review").header("Authorization", "Bearer " + b.editor().token()));
	}

	private ResultActions reviewTemplate(Brand b, User reviewer, String collectionId, String templateId)
			throws Exception {
		return mockMvc.perform(post(collectionUrl(b, collectionId) + "/templates/" + templateId + "/review")
				.with(stepUp(reviewer, b.brandId(), "TEMPLATE:APPROVE"))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"decision\":\"APPROVE\",\"comment\":null}"));
	}

	private ResultActions publishTemplate(Brand b, User reviewer, String collectionId, String templateId)
			throws Exception {
		return mockMvc.perform(post(collectionUrl(b, collectionId) + "/templates/" + templateId + "/publish")
				.with(stepUp(reviewer, b.brandId(), "TEMPLATE:PUBLISH")));
	}

	/**
	 * The collection keeps the expected status and its original name, i.e. the rejected call changed nothing. Before
	 * approval no reviewer data may be recorded either.
	 */
	private void assertCollection(Brand b, String collectionId, String expectedStatus) throws Exception {
		ResultActions result = mockMvc.perform(get(collectionUrl(b, collectionId))
						.header("Authorization", "Bearer " + b.editor().token()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.releaseStatus").value(expectedStatus))
				.andExpect(jsonPath("$.name").value(COLLECTION_NAME));
		if (expectedStatus.equals("DRAFT") || expectedStatus.equals("READY_FOR_REVIEW")) {
			result.andExpect(jsonPath("$.reviewedByUserId").doesNotExist())
					.andExpect(jsonPath("$.reviewedAt").doesNotExist());
		}
	}

	// ---- users, brands, auth ------------------------------------------------------------------------------

	private String createActiveBrand(String adminToken) throws Exception {
		String code = "coll-" + UUID.randomUUID().toString().substring(0, 8);
		String response = mockMvc.perform(post("/api/v1/brands")
						.header("Authorization", "Bearer " + adminToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"brandCode":"%s","name":"%s","description":"Collection lifecycle rejection test"}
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
		String email = "coll-" + roleName.toLowerCase() + "-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"email":"%s","displayName":"Collection Test User","password":"%s"}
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

	/** A BRAND_ADMIN token (for the given brand only) that carries MFA strength, as review/publish/retire require. */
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
