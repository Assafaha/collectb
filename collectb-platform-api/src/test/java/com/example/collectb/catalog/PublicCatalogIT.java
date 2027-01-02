package com.example.collectb.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
import com.jayway.jsonpath.JsonPath;

/** R-13: the anonymous catalog shows published content of active brands, and nothing else. */
@SpringBootTest
@AutoConfigureMockMvc
@Import({ PostgresTestcontainerConfiguration.class, MediaContentUrlIT.StubStorage.class })
class PublicCatalogIT {

	private static final String[] HIDDEN_STATUSES = { "DRAFT", "READY_FOR_REVIEW", "CHANGES_REQUESTED", "APPROVED",
			"RETIRED" };

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbc;

	private ResultActions read(String path) throws Exception {
		return mockMvc.perform(get("/api/v1/catalog" + path));
	}

	private void hidden(String path) throws Exception {
		read(path).andExpect(status().isNotFound());
	}

	private UUID brand(String licenseStatus) {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				insert into brand (brand_id, brand_code, name, description, license_status, created_by_user_id)
				values (?, ?, ?, 'public', ?, (select user_id from platform_user limit 1))
				""", id, "pc-" + id, "000 " + id, licenseStatus);
		return id;
	}

	private UUID collection(UUID brandId, String releaseStatus, Instant releaseStartAt) {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				insert into collection (collection_id, brand_id, collection_code, name, release_status,
						release_start_at, created_by_user_id)
				values (?, ?, ?, 'Set', ?, ?, (select user_id from platform_user limit 1))
				""", id, brandId, "c-" + id, releaseStatus,
				releaseStartAt == null ? null : java.sql.Timestamp.from(releaseStartAt));
		return id;
	}

	private UUID asset(UUID brandId, String storageUri) {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				insert into media_asset (media_asset_id, brand_id, asset_type, storage_uri, content_type, checksum)
				values (?, ?, 'ARTWORK', ?, 'image/png', ?)
				""", id, brandId, storageUri, "a".repeat(64));
		return id;
	}

	private UUID template(UUID collectionId, UUID mediaAssetId, String publishStatus) {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				insert into collectible_template (template_id, collection_id, media_asset_id, template_code,
						display_name, edition_size, publish_status,
						created_by_user_id)
				values (?, ?, ?, ?, 'Card', 10, ?, (select user_id from platform_user limit 1))
				""", id, collectionId, mediaAssetId, "t-" + id, publishStatus);
		return id;
	}

	private static String objectUri(UUID brandId) {
		return "stub:/brands/" + brandId + "/media/" + UUID.randomUUID() + "/card.png";
	}

	@Test
	void anonymousVisitorsBrowsePublishedContentWithoutInternalFields() throws Exception {
		UUID brand = brand("ACTIVE");
		UUID collection = collection(brand, "PUBLISHED", null);
		UUID template = template(collection, asset(brand, objectUri(brand)), "PUBLISHED");

		read("/brands?size=100").andExpect(status().isOk())
				.andExpect(jsonPath("$.items[*].brandId").value(hasItem(brand.toString())));
		String brandBody = read("/brands/" + brand).andReturn().getResponse().getContentAsString();
		assertThat(JsonPath.<Map<String, Object>>read(brandBody, "$").keySet())
				.containsExactlyInAnyOrder("brandId", "brandCode", "name", "description");
		read("/brands/" + brand + "/collections").andExpect(jsonPath("$.totalItems").value(1));
		String collectionBody = read("/collections/" + collection).andReturn().getResponse().getContentAsString();
		assertThat(JsonPath.<Map<String, Object>>read(collectionBody, "$").keySet()).containsExactlyInAnyOrder(
				"collectionId", "brandId", "collectionCode", "name", "description", "releaseStartAt", "releaseEndAt");
		String listed = read("/collections/" + collection + "/templates").andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		assertThat(JsonPath.<Map<String, Object>>read(listed, "$.items[0]").keySet()).containsExactlyInAnyOrder(
				"templateId", "collectionId", "templateCode", "displayName", "rarity", "editionSize", "traits",
				"mediaUrl", "mediaContentType");
		assertThat(listed).doesNotContain("stub:", "urn:internal", "a".repeat(64));
		read("/templates/" + template).andExpect(status().isOk())
				.andExpect(jsonPath("$.mediaUrl").value("/api/v1/catalog/templates/" + template + "/media"))
				.andExpect(jsonPath("$.mediaContentType").value("image/png"));
		read("/templates/" + template + "/media").andExpect(status().isFound())
				.andExpect(header().string("Location", startsWith("https://download.example.test/brands/" + brand)));
	}

	@Test
	void unpublishedTemplatesAreLeftOutAndTheirArtworkIsUnreachable() throws Exception {
		UUID brand = brand("ACTIVE");
		UUID collection = collection(brand, "PUBLISHED", null);
		UUID published = template(collection, null, "PUBLISHED");

		for (String status : HIDDEN_STATUSES) {
			UUID hiddenTemplate = template(collection, asset(brand, objectUri(brand)), status);
			hidden("/templates/" + hiddenTemplate);
			hidden("/templates/" + hiddenTemplate + "/media");
		}
		read("/collections/" + collection + "/templates")
				.andExpect(jsonPath("$.items[*].templateId").value(containsInAnyOrder(published.toString())));
		read("/templates/" + published).andExpect(jsonPath("$.mediaUrl").value(org.hamcrest.Matchers.nullValue()));
		hidden("/templates/" + published + "/media");
		hidden("/templates/" + UUID.randomUUID());
	}

	@Test
	void aPublishedTemplateStaysHiddenUntilItsCollectionAndBrandAreVisible() throws Exception {
		UUID active = brand("ACTIVE");
		var cases = new java.util.ArrayList<UUID[]>();
		for (String status : HIDDEN_STATUSES) {
			cases.add(new UUID[] { active, collection(active, status, null) });
		}
		cases.add(new UUID[] { active, collection(active, "PUBLISHED", Instant.now().plus(1, ChronoUnit.DAYS)) });
		for (String license : new String[] { "DRAFT", "SUSPENDED", "TERMINATED" }) {
			UUID brand = brand(license);
			cases.add(new UUID[] { brand, collection(brand, "PUBLISHED", null) });
			hidden("/brands/" + brand);
			hidden("/brands/" + brand + "/collections");
			read("/brands?size=100").andExpect(jsonPath("$.items[*].brandId").value(not(hasItem(brand.toString()))));
		}

		for (UUID[] brandAndCollection : cases) {
			UUID template = template(brandAndCollection[1],
					asset(brandAndCollection[0], objectUri(brandAndCollection[0])), "PUBLISHED");
			hidden("/collections/" + brandAndCollection[1]);
			hidden("/collections/" + brandAndCollection[1] + "/templates");
			hidden("/templates/" + template);
			hidden("/templates/" + template + "/media");
		}
		read("/brands/" + active + "/collections").andExpect(jsonPath("$.totalItems").value(0));
	}

	@Test
	void artworkOutsideTheStorageAndOtherBrandsAssetsAreNotServed() throws Exception {
		UUID brand = brand("ACTIVE");
		UUID other = brand("ACTIVE");
		UUID collection = collection(brand, "PUBLISHED", null);

		hidden("/templates/" + template(collection, asset(brand, "https://elsewhere.test/a.png"), "PUBLISHED")
				+ "/media");
		hidden("/templates/" + template(collection, asset(other, objectUri(other)), "PUBLISHED") + "/media");
	}

	@Test
	void brandsAndCollectionsAreSearchedByNameWithinWhatIsPublic() throws Exception {
		UUID brand = brand("ACTIVE");
		UUID other = brand("ACTIVE");
		UUID hiddenBrand = brand("SUSPENDED");
		String word = "Zebra" + brand.toString().substring(0, 8);
		UUID found = named(collection(brand, "PUBLISHED", null), "Big " + word + " set");
		named(collection(brand, "PUBLISHED", null), "Another set");
		named(collection(other, "DRAFT", null), word);
		named(collection(other, "PUBLISHED", Instant.now().plus(1, ChronoUnit.DAYS)), word);
		named(collection(hiddenBrand, "PUBLISHED", null), word);

		read("/brands?q=" + word.toLowerCase()).andExpect(jsonPath("$.items[*].brandId")
				.value(containsInAnyOrder(brand.toString())));
		read("/brands?q=000 " + other).andExpect(jsonPath("$.items[*].brandId")
				.value(containsInAnyOrder(other.toString())));
		// a brand that is not public is not found by its own name either
		read("/brands?q=000 " + hiddenBrand).andExpect(jsonPath("$.totalItems").value(0));
		read("/brands/" + brand + "/collections?q=" + word).andExpect(jsonPath("$.items[*].collectionId")
				.value(containsInAnyOrder(found.toString())));
		read("/brands/" + brand + "/collections").andExpect(jsonPath("$.totalItems").value(2));
		// wildcards are ordinary characters
		read("/brands/" + brand + "/collections?q=%").andExpect(jsonPath("$.totalItems").value(0));
		read("/brands?q=" + "a".repeat(101)).andExpect(status().isBadRequest());
		read("/brands?q=" + (char) 0).andExpect(status().isBadRequest());
	}

	@Test
	void aCollectionsCardsAreSearchedFilteredAndSorted() throws Exception {
		UUID brand = brand("ACTIVE");
		UUID collection = collection(brand, "PUBLISHED", null);
		UUID common = rarity(brand, "Common", 1);
		UUID rare = rarity(brand, "Rare", 2);
		UUID unused = rarity(brand, "Unreleased", 3);
		UUID ant = card(collection, "a1", "Ant", common, 500, "PUBLISHED");
		UUID cat = card(collection, "a2", "cat", rare, 10, "PUBLISHED");
		UUID bee = card(collection, "a3", "Bee", null, 100, "PUBLISHED");
		card(collection, "a4", "Secret bee", unused, 1, "APPROVED");
		String path = "/collections/" + collection + "/templates";

		read(path).andExpect(jsonPath("$.items[*].templateId").value(contains(ids(ant, cat, bee))));
		read(path + "?sort=NAME").andExpect(jsonPath("$.items[*].templateId").value(contains(ids(ant, bee, cat))));
		read(path + "?sort=RARITY").andExpect(jsonPath("$.items[*].templateId").value(contains(ids(cat, ant, bee))));
		read(path + "?sort=EDITION").andExpect(jsonPath("$.items[*].templateId").value(contains(ids(cat, bee, ant))));
		read(path + "?q=BEE").andExpect(jsonPath("$.items[*].templateId").value(contains(ids(bee))));
		read(path + "?rarity=Rare").andExpect(jsonPath("$.items[*].templateId").value(contains(ids(cat))));
		read(path + "?rarity=Unreleased").andExpect(jsonPath("$.totalItems").value(0));
		read(path + "?sort=RARITY&size=1&page=1").andExpect(jsonPath("$.totalItems").value(3))
				.andExpect(jsonPath("$.items[0].templateId").value(ant.toString()));
		read("/collections/" + collection + "/rarities").andExpect(jsonPath("$").value(contains("Rare", "Common")));
		read(path + "?sort=PRICE").andExpect(status().isBadRequest());
		read(path + "?q=" + "a".repeat(101)).andExpect(status().isBadRequest());
		read(path + "?rarity=" + "a".repeat(101)).andExpect(status().isBadRequest());
		UUID suspended = brand("SUSPENDED");
		for (UUID unseen : new UUID[] { collection(brand, "DRAFT", null),
				collection(brand, "PUBLISHED", Instant.now().plus(1, ChronoUnit.DAYS)),
				collection(suspended, "PUBLISHED", null) }) {
			hidden("/collections/" + unseen + "/rarities");
			hidden("/collections/" + unseen + "/templates?q=a&sort=RARITY");
		}
	}

	private static String[] ids(UUID... ids) {
		return java.util.Arrays.stream(ids).map(UUID::toString).toArray(String[]::new);
	}

	private UUID named(UUID collectionId, String name) {
		jdbc.update("update collection set name = ? where collection_id = ?", name, collectionId);
		return collectionId;
	}

	private UUID rarity(UUID brandId, String name, int level) {
		UUID id = UUID.randomUUID();
		jdbc.update("insert into rarity (rarity_id, brand_id, name, sort_order) values (?, ?, ?, ?)", id, brandId, name,
				level);
		return id;
	}

	private UUID card(UUID collectionId, String code, String name, UUID rarityId, int editionSize, String status) {
		UUID id = template(collectionId, null, status);
		jdbc.update("""
				update collectible_template set template_code = ?, display_name = ?, rarity_id = ?, edition_size = ?
				where template_id = ?""", code, name, rarityId, editionSize, id);
		return id;
	}

	@Test
	void pagesAreBoundedAndOnlyReadsAreOpen() throws Exception {
		read("/brands?size=101").andExpect(status().isBadRequest());
		read("/brands?size=0").andExpect(status().isBadRequest());
		read("/brands?page=-1").andExpect(status().isBadRequest());
		read("/brands?page=abc").andExpect(status().isBadRequest());
		read("/templates/not-a-uuid").andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/v1/catalog/brands").contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(401, 403, 302));
		mockMvc.perform(get("/api/v1/brands/" + brand("ACTIVE") + "/collections"))
				.andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(401, 403, 302));
	}
}
