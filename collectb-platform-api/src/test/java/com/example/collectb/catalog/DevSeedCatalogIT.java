package com.example.collectb.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.catalog.service.MediaObjectKeys;

/** The development sample catalog (007-seed-catalog-demo.xml) is applied under the development profile and is consistent. */
@SpringBootTest
@Import(PostgresTestcontainerConfiguration.class)
class DevSeedCatalogIT {

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void thePokemonBrandHasAPublishedSampleCollectionAndTemplateWithArtwork() {
		Map<String, Object> collection = jdbc.queryForMap(
				"select * from collection where collection_id = ?", UUID.fromString("22222222-2222-2222-2222-222222222222"));
		assertThat(collection.get("brand_id")).isEqualTo(DevSeedMediaUploader.BRAND_ID);
		assertThat(collection.get("release_status")).isEqualTo("PUBLISHED");

		Map<String, Object> template = jdbc.queryForMap(
				"select * from collectible_template where template_id = ?", UUID.fromString("44444444-4444-4444-4444-444444444444"));
		assertThat(template.get("collection_id")).isEqualTo(collection.get("collection_id"));
		assertThat(template.get("media_asset_id")).isEqualTo(DevSeedMediaUploader.MEDIA_ASSET_ID);
		assertThat(template.get("publish_status")).isEqualTo("PUBLISHED");
		assertThat(((Number) template.get("edition_size")).intValue()).isPositive();
		assertThat(template.get("traits").toString()).contains("Fire");
	}

	@Test
	void seededContentWasAuthoredAndReviewedByDifferentUsers() {
		for (String sql : new String[] {
				"select created_by_user_id, reviewed_by_user_id from collection where collection_id = '22222222-2222-2222-2222-222222222222'",
				"select created_by_user_id, reviewed_by_user_id from collectible_template where template_id = '44444444-4444-4444-4444-444444444444'"}) {
			Map<String, Object> row = jdbc.queryForMap(sql);
			assertThat(row.get("reviewed_by_user_id")).isNotNull().isNotEqualTo(row.get("created_by_user_id"));
		}
	}

	@Test
	void theDemoSetHasPublishedTemplatesOfEveryRarityWithProvisionedSerials() {
		UUID demoSet = UUID.fromString("22222222-2222-2222-2222-222222222223");
		assertThat(jdbc.queryForList("""
				select r.name || ':' || count(*) from collectible_template t join rarity r using (rarity_id)
				where collection_id = ? and publish_status = 'PUBLISHED' group by r.name
				""", String.class, demoSet))
				.containsExactlyInAnyOrder("Common:22", "Uncommon:16", "Rare:10", "Holo Rare:6", "Ultra Rare:4",
						"Secret Rare:2");

		assertThat(jdbc.queryForObject("""
				select count(*) from collectible_template t
				where t.collection_id in (select collection_id from collection where brand_id = ?)
				  and t.collection_id in ('22222222-2222-2222-2222-222222222222', ?)
				  and t.edition_size <> (select count(*) from edition_serial s where s.template_id = t.template_id)
				""", Integer.class, DevSeedMediaUploader.BRAND_ID, demoSet)).isZero();
	}

	@Test
	void everyArtworkRowMatchesItsBundledImageAndPointsAtAValidBrandKey() throws Exception {
		List<Map<String, Object>> assets = jdbc.queryForList("select * from media_asset where brand_id = ?",
				DevSeedMediaUploader.BRAND_ID);
		assertThat(assets).hasSize(60); // the Celebrations Charizard plus one per Kanto template except Charizard

		for (Map<String, Object> asset : assets) {
			URI uri = URI.create((String) asset.get("storage_uri"));
			String fileName = uri.getPath().substring(uri.getPath().lastIndexOf('/') + 1);
			byte[] image = new ClassPathResource(DevSeedMediaUploader.RESOURCE_DIR + fileName).getContentAsByteArray();

			assertThat(asset.get("content_type")).isEqualTo("image/png");
			assertThat(((Number) asset.get("file_size_bytes")).longValue()).as(fileName).isEqualTo(image.length);
			assertThat(asset.get("checksum")).as(fileName)
					.isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(image)));

			assertThat(uri.getScheme()).isEqualTo("s3");
			String key = uri.getPath().substring(1);
			assertThat(MediaObjectKeys.requireOwnedBy(DevSeedMediaUploader.BRAND_ID, key)).isEqualTo(key);
		}
	}

	@Test
	void everyKantoTemplateHasArtworkOfItsOwnPokemon() {
		UUID demoSet = UUID.fromString("22222222-2222-2222-2222-222222222223");
		assertThat(jdbc.queryForObject(
				"select count(*) from collectible_template where collection_id = ? and media_asset_id is null",
				Integer.class, demoSet)).isZero();

		// the file name starts with the Pokemon's name, so a mismatched row/template pairing is caught
		assertThat(jdbc.queryForList("""
				select t.display_name from collectible_template t join media_asset m on m.media_asset_id = t.media_asset_id
				where t.collection_id = ?
				  and lower(split_part(m.storage_uri, '/', 8)) not like lower(t.display_name) || '-%'
				""", String.class, demoSet)).containsExactly("Charizard"); // reuses the Celebrations cel25c-004 artwork
	}
}
