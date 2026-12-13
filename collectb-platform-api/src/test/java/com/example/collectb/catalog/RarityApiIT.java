package com.example.collectb.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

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
import com.example.collectb.pack.PackFixtures;

/** PK-24: each brand's ordered rarity list, and templates picking their rarity from it. */
@SpringBootTest(properties = "collectb.catalog.allow-development-mfa-bypass=false")
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class RarityApiIT {

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private EditionAllocationService editions;
	@Autowired
	private JdbcTemplate jdbc;

	private PackFixtures fixtures;
	private UUID brandId;
	private String base;
	private PackFixtures.Actor admin;
	private PackFixtures.Actor editor;
	private PackFixtures.Actor viewer;

	@BeforeEach
	void setUp() {
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		base = "/api/v1/brands/" + brandId;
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

	private String add(String name) throws Exception {
		String response = mockMvc.perform(json(post(base + "/rarities"), "{\"name\":\"" + name + "\"}")
				.with(admin.http("pwd"))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		return response.split("\"rarityId\":\"")[1].split("\"")[0];
	}

	private String order(String... ids) {
		return "{\"rarityIds\":[\"" + String.join("\",\"", ids) + "\"]}";
	}

	private String template(UUID collectionId, String rarityId) {
		return """
				{"templateCode":"T-%s","displayName":"Card","rarityId":"%s","editionSize":10,
				 "metadataSchemaVersion":"1.0","metadataUri":"https://example.com/t.json","traits":{}}
				""".formatted(UUID.randomUUID(), rarityId);
	}

	@Test
	void theSeededRolesHoldTheRarityPermissions() {
		for (var expected : List.of(List.of("BRAND_VIEWER", 1), List.of("BRAND_EDITOR", 1),
				List.of("BRAND_ADMIN", 4))) {
			assertThat(jdbc.queryForObject("""
					SELECT count(*) FROM role_permission rp JOIN role r USING (role_id)
					JOIN permission p USING (permission_id)
					WHERE r.role_name = ? AND p.permission_key LIKE 'RARITY:%'
					""", Integer.class, expected.get(0))).as((String) expected.get(0)).isEqualTo(expected.get(1));
		}
	}

	@Test
	void theListKeepsItsOrderAndRefusesStaleOrDuplicateChanges() throws Exception {
		String common = add("Common");
		String rare = add("Rare");
		mockMvc.perform(json(post(base + "/rarities"), "{\"name\":\"rare\"}").with(admin.http("pwd")))
				.andExpect(status().isConflict());
		mockMvc.perform(json(post(base + "/rarities"), "{\"name\":\"  \"}").with(admin.http("pwd")))
				.andExpect(status().isBadRequest());

		mockMvc.perform(json(put(base + "/rarity-order"), order(rare, common)).with(admin.http("pwd")))
				.andExpect(status().isOk());
		mockMvc.perform(get(base + "/rarities").with(viewer.http("pwd"))).andExpect(status().isOk())
				.andExpect(jsonPath("$[0].name").value("Rare")).andExpect(jsonPath("$[1].sortOrder").value(2));
		mockMvc.perform(json(put(base + "/rarity-order"), order(rare)).with(admin.http("pwd")))
				.andExpect(status().isConflict());

		mockMvc.perform(json(put(base + "/rarities/" + common), "{\"name\":\"Basic\"}").with(admin.http("pwd")))
				.andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Basic"));
		mockMvc.perform(delete(base + "/rarities/" + common).with(admin.http("pwd")))
				.andExpect(status().isNoContent());
	}

	@Test
	void onlyBrandAdminsChangeTheListAndOtherBrandsSeeNothing() throws Exception {
		String rare = add("Rare");
		var outsider = fixtures.actor(fixtures.brand(), "BRAND_ADMIN");

		for (var actor : List.of(editor, viewer, outsider)) {
			for (MockHttpServletRequestBuilder request : List.of(
					json(post(base + "/rarities"), "{\"name\":\"New\"}"),
					json(put(base + "/rarities/" + rare), "{\"name\":\"New\"}"),
					json(put(base + "/rarity-order"), order(rare)), delete(base + "/rarities/" + rare))) {
				mockMvc.perform(request.with(actor.http("mfa"))).andExpect(status().isForbidden());
			}
		}
		mockMvc.perform(get(base + "/rarities").with(editor.http("pwd"))).andExpect(status().isOk());
		mockMvc.perform(get(base + "/rarities").with(outsider.http("mfa"))).andExpect(status().isForbidden());
		assertThat(jdbc.queryForList("SELECT name FROM rarity WHERE brand_id = ?", String.class, brandId))
				.containsExactly("Rare");
	}

	@Test
	void aRarityAPackUsesCannotBeDeleted() throws Exception {
		String rare = add("Rare");
		UUID collectionId = fixtures.collection(brandId, "PUBLISHED");
		UUID definition = fixtures.pack(brandId, collectionId, "DRAFT", null, null);
		UUID slotId = UUID.randomUUID();
		jdbc.update("INSERT INTO pack_slot (pack_slot_id, pack_definition_id, slot_order, item_count) "
				+ "VALUES (?, ?, 1, 1)", slotId, definition);
		jdbc.update("INSERT INTO pack_slot_rarity (pack_slot_id, rarity_id, weight_bp) VALUES (?, ?::uuid, 10000)",
				slotId, rare);

		mockMvc.perform(delete(base + "/rarities/" + rare).with(admin.http("pwd"))).andExpect(status().isConflict())
				.andExpect(content().string("The rarity is used by packs"));
	}

	@Test
	void templatesPickTheirRarityFromTheirOwnBrandsList() throws Exception {
		String rare = add("Rare");
		UUID collectionId = fixtures.collection(brandId, "DRAFT");
		String templates = base + "/collections/" + collectionId + "/templates";

		String created = mockMvc.perform(json(post(templates), template(collectionId, rare)).with(editor.http("pwd")))
				.andExpect(status().isCreated()).andExpect(jsonPath("$.rarity").value("Rare"))
				.andExpect(jsonPath("$.rarityId").value(rare)).andReturn().getResponse().getContentAsString();
		mockMvc.perform(get(templates).with(viewer.http("pwd"))).andExpect(jsonPath("$[0].rarity").value("Rare"));

		UUID otherBrand = fixtures.brand();
		UUID foreign = UUID.randomUUID();
		jdbc.update("INSERT INTO rarity (rarity_id, brand_id, name, sort_order) VALUES (?, ?, 'Theirs', 1)", foreign,
				otherBrand);
		mockMvc.perform(json(post(templates), template(collectionId, foreign.toString())).with(editor.http("pwd")))
				.andExpect(status().isBadRequest());

		// another brand's rarity id under this brand does not exist
		mockMvc.perform(json(put(base + "/rarities/" + foreign), "{\"name\":\"Mine\"}").with(admin.http("pwd")))
				.andExpect(status().isNotFound());
		mockMvc.perform(delete(base + "/rarities/" + foreign).with(admin.http("pwd"))).andExpect(status().isNotFound());

		// in use: no delete; once in review, no rename either
		mockMvc.perform(delete(base + "/rarities/" + rare).with(admin.http("pwd"))).andExpect(status().isConflict());
		String templateId = created.split("\"templateId\":\"")[1].split("\"")[0];
		jdbc.update("UPDATE collectible_template SET publish_status = 'READY_FOR_REVIEW' WHERE template_id = ?::uuid",
				templateId);
		mockMvc.perform(json(put(base + "/rarities/" + rare), "{\"name\":\"Epic\"}").with(admin.http("pwd")))
				.andExpect(status().isConflict());
		for (String frozen : List.of("PUBLISHED", "RETIRED")) {
			jdbc.update("UPDATE collectible_template SET publish_status = ? WHERE template_id = ?::uuid", frozen,
					templateId);
			mockMvc.perform(json(put(base + "/rarities/" + rare), "{\"name\":\"Epic\"}").with(admin.http("pwd")))
					.andExpect(status().isConflict());
		}
		jdbc.update("UPDATE collectible_template SET publish_status = 'DRAFT' WHERE template_id = ?::uuid", templateId);
		mockMvc.perform(json(put(base + "/rarities/" + rare), "{\"name\":\"Epic\"}").with(admin.http("pwd")))
				.andExpect(status().isOk());
	}
}
