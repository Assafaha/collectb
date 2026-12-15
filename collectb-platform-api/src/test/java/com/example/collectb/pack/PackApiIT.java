package com.example.collectb.pack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.nullValue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.EditionAllocationService;

/** PK-12: the pack REST API, brand isolation and the permission matrix. */
@SpringBootTest(properties = "collectb.catalog.allow-development-mfa-bypass=false")
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class PackApiIT {

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private EditionAllocationService editions;
	@Autowired
	private JdbcTemplate jdbc;

	private PackFixtures fixtures;
	private UUID brandId;
	private String base;
	private String body;
	private PackFixtures.Actor admin;
	private PackFixtures.Actor editor;
	private PackFixtures.Actor viewer;

	@BeforeEach
	void setUp() {
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		UUID collectionId = fixtures.collection(brandId, "PUBLISHED");
		fixtures.template(collectionId, "PUBLISHED", 5);
		UUID common = fixtures.rarity(brandId, "Common");
		base = "/api/v1/brands/" + brandId + "/packs";
		body = """
				{"name":"Starter","priceMinor":499,"currency":"USD",
				 "collectionId":"%s","cardCount":1,
				 "slots":[{"itemCount":1,"options":[{"rarityId":"%s","weightBp":10000}]}],"version":%%d}
				""".formatted(collectionId, common);
		admin = fixtures.actor(brandId, "BRAND_ADMIN");
		editor = fixtures.actor(brandId, "BRAND_EDITOR");
		viewer = fixtures.actor(brandId, "BRAND_VIEWER");
	}

	@AfterEach
	void cleanUp() {
		fixtures.cleanUp();
	}

	private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String content) {
		return request.contentType(MediaType.APPLICATION_JSON).content(content);
	}

	private String create() throws Exception {
		String response = mockMvc.perform(json(post(base), body.formatted(0)).with(editor.http("pwd")))
				.andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT"))
				.andExpect(jsonPath("$.cardCount").value(1))
				.andExpect(jsonPath("$.slots[0].options[0].rarityName").value("Common"))
				.andExpect(jsonPath("$.slots[0].options[0].templateCount").value(1)).andReturn().getResponse().getContentAsString();
		return base + "/" + response.split("\"packDefinitionId\":\"")[1].split("\"")[0];
	}

	private long version(String url) throws Exception {
		String response = mockMvc.perform(get(url).with(viewer.http("pwd"))).andExpect(status().isOk()).andReturn()
				.getResponse().getContentAsString();
		return Long.parseLong(response.split("\"version\":")[1].split("[,}]")[0]);
	}

	@Test
	void theLifecycleWorksOverHttp() throws Exception {
		String pack = create();
		mockMvc.perform(json(put(pack), body.formatted(version(pack))).with(editor.http("pwd")))
				.andExpect(status().isOk());
		mockMvc.perform(json(put(pack), body.formatted(0)).with(editor.http("pwd"))).andExpect(status().isConflict());
		mockMvc.perform(post(pack + "/submit-for-review").with(editor.http("pwd"))).andExpect(status().isOk());
		mockMvc.perform(json(post(pack + "/review"),
				"{\"decision\":\"APPROVE\",\"version\":" + version(pack) + "}").with(admin.http("mfa")))
				.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
		mockMvc.perform(json(post(pack + "/publish"), "{\"version\":" + version(pack) + "}").with(admin.http("mfa")))
				.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));
		mockMvc.perform(json(put(pack), body.formatted(version(pack))).with(admin.http("mfa")))
				.andExpect(status().isConflict());
		mockMvc.perform(post(pack + "/retire").with(admin.http("mfa"))).andExpect(status().isOk());
		mockMvc.perform(get(base).with(viewer.http("pwd"))).andExpect(status().isOk())
				.andExpect(jsonPath("$[0].status").value("RETIRED"));
	}

	@Test
	void fractionsAreRefusedAndADraftCanBeDeleted() throws Exception {
		String valid = body.formatted(0);
		for (String bad : List.of(valid.replace("\"priceMinor\":499", "\"priceMinor\":4.99"),
				valid.replace("\"itemCount\":1", "\"itemCount\":1.9"),
				valid.replace("\"cardCount\":1", "\"cardCount\":1.5"),
				valid.replace("\"weightBp\":10000", "\"weightBp\":9999.5"))) {
			mockMvc.perform(json(post(base), bad).with(editor.http("pwd"))).andExpect(status().isBadRequest());
		}
		String pack = create();
		mockMvc.perform(delete(pack).with(editor.http("pwd"))).andExpect(status().isNoContent());
		mockMvc.perform(get(pack).with(editor.http("pwd"))).andExpect(status().isNotFound());
	}

	@Test
	void thePurchaseLimitIsSavedAndCleared() throws Exception {
		String pack = create();
		mockMvc.perform(get(pack).with(viewer.http("pwd"))).andExpect(jsonPath("$.maxPerCollector").value(nullValue()));
		for (String bad : List.of("0", "-1", "1.5", "10001")) {
			mockMvc.perform(json(put(pack), limited(bad, version(pack))).with(editor.http("pwd")))
					.andExpect(status().isBadRequest());
		}
		mockMvc.perform(json(put(pack), limited("2", version(pack))).with(editor.http("pwd")))
				.andExpect(status().isOk()).andExpect(jsonPath("$.maxPerCollector").value(2));
		mockMvc.perform(get(pack).with(viewer.http("pwd"))).andExpect(jsonPath("$.maxPerCollector").value(2));
		// an update is the whole pack: leaving the limit out removes it
		mockMvc.perform(json(put(pack), body.formatted(version(pack))).with(editor.http("pwd")))
				.andExpect(status().isOk()).andExpect(jsonPath("$.maxPerCollector").value(nullValue()));
	}

	private String limited(String max, long version) {
		return body.formatted(version).replace("\"cardCount\":1,", "\"cardCount\":1,\"maxPerCollector\":" + max + ",");
	}

	@Test
	void anotherBrandSeesAndChangesNothing() throws Exception {
		String pack = create();
		UUID otherBrand = fixtures.brand();
		var outsider = fixtures.actor(otherBrand, "BRAND_ADMIN");

		for (MockHttpServletRequestBuilder request : List.of(get(base), get(pack), delete(pack),
				json(post(base), body.formatted(0)), post(pack + "/submit-for-review"),
				post(pack + "/withdraw-from-review"), post(pack + "/retire"))) {
			mockMvc.perform(request.with(outsider.http("mfa"))).andExpect(status().isForbidden());
		}
		// under the outsider's own brand the id does not exist
		String elsewhere = pack.replace(brandId.toString(), otherBrand.toString());
		mockMvc.perform(get(elsewhere).with(outsider.http("mfa"))).andExpect(status().isNotFound());
		mockMvc.perform(delete(elsewhere).with(outsider.http("mfa"))).andExpect(status().isNotFound());
		mockMvc.perform(get(base.replace(brandId.toString(), otherBrand.toString())).with(outsider.http("mfa")))
				.andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
		assertThat(version(pack)).isZero();
	}

	@Test
	void theRolesGetOnlyTheirOwnActions() throws Exception {
		mockMvc.perform(get(base)).andExpect(status().isUnauthorized());
		String pack = create();
		for (MockHttpServletRequestBuilder request : List.of(delete(pack), json(post(base), body.formatted(0)),
				json(put(pack), body.formatted(0)), post(pack + "/submit-for-review"))) {
			mockMvc.perform(request.with(viewer.http("mfa"))).andExpect(status().isForbidden());
		}
		mockMvc.perform(post(pack + "/submit-for-review").with(editor.http("mfa"))).andExpect(status().isOk());
		for (MockHttpServletRequestBuilder request : List.of(
				json(post(pack + "/review"), "{\"decision\":\"APPROVE\",\"version\":1}"),
				json(post(pack + "/publish"), "{\"version\":1}"), post(pack + "/retire"))) {
			mockMvc.perform(request.with(editor.http("mfa"))).andExpect(status().isForbidden());
		}
		mockMvc.perform(json(post(pack + "/review"), "{\"decision\":\"APPROVE\"}").with(admin.http("mfa")))
				.andExpect(status().isBadRequest());
	}

	@Test
	void theSeededRolesHoldThePackPermissions() {
		for (var expected : List.of(List.of("BRAND_VIEWER", 1), List.of("BRAND_EDITOR", 6),
				List.of("BRAND_ADMIN", 9))) {
			assertThat(jdbc.queryForObject("""
					SELECT count(*) FROM role_permission rp JOIN role r USING (role_id)
					JOIN permission p USING (permission_id)
					WHERE r.role_name = ? AND p.permission_key LIKE 'PACK:%'
					""", Integer.class, expected.get(0))).as((String) expected.get(0)).isEqualTo(expected.get(1));
		}
		assertThat(jdbc.queryForObject("""
				SELECT count(DISTINCT rp.role_id) FROM role_permission rp JOIN permission p USING (permission_id)
				WHERE p.permission_key LIKE 'PACK:%'
				""", Integer.class)).isEqualTo(3);
	}
}
