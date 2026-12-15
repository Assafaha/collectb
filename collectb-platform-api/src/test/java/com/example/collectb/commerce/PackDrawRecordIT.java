package com.example.collectb.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.adc.service.PackDraw;
import com.example.collectb.adc.service.PackHoldService;
import com.example.collectb.adc.service.SecurePackDraw;
import com.example.collectb.pack.PackFixtures;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** PK-22: a held pack keeps a draw record from which its contents can be reproduced. */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false", "collectb.pack-mint.enabled=false" })
@Import(PostgresTestcontainerConfiguration.class)
class PackDrawRecordIT {

	@Autowired
	private PackHoldService packs;
	@Autowired
	private SecurePackDraw draw;
	@Autowired
	private EditionAllocationService editions;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private TransactionTemplate tx;
	@Autowired
	private JsonMapper json;

	private PackFixtures fixtures;
	private UUID brandId;
	private UUID collectionId;

	@BeforeEach
	void setUp() {
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		collectionId = fixtures.collection(brandId, "PUBLISHED");
	}

	@AfterEach
	void cleanUp() {
		fixtures.cleanUp();
	}

	@Test
	void theStoredSeedAndInputReproduceTheContents() throws Exception {
		UUID common = fixtures.rarity(brandId, "Common");
		List<UUID> pool = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			pool.add(fixtures.template(collectionId, "PUBLISHED", 20));
		}
		UUID soldOut = fixtures.template(collectionId, "PUBLISHED", 1);
		UUID definition = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null,
				new PackFixtures.Slot(3, pool.toArray(UUID[]::new)));
		UUID slotId = jdbc.queryForObject("SELECT pack_slot_id FROM pack_slot WHERE pack_definition_id = ?",
				UUID.class, definition);
		// as if its last serial went between reading the pool and claiming
		jdbc.update("DELETE FROM edition_serial WHERE template_id = ?", soldOut);
		pool.add(soldOut);
		var slots = List.of(new PackDraw.DrawSlot(slotId, 3, List.of(new PackDraw.Option(common, 10_000))));
		Set<String> contents = new HashSet<>();
		Set<UUID> everSkipped = new HashSet<>();

		for (int round = 0; round < 15; round++) {
			UUID packId = tx.execute(status -> packs.hold(UUID.randomUUID(), UUID.randomUUID(), definition, brandId, slots, Map.of(common, pool)));

			Map<String, Object> record = jdbc.queryForMap("""
					SELECT d.algorithm, d.seed, d.input_digest, d.skipped::text AS skipped, i.input
					FROM pack_draw d JOIN pack_draw_input i USING (input_digest) WHERE pack_id = ?
					""", packId);
			assertThat(record.get("algorithm")).isEqualTo(SecurePackDraw.ALGORITHM);
			String text = (String) record.get("input");
			assertThat((byte[]) record.get("input_digest"))
					.isEqualTo(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
			PackDraw.Input input = json.readValue(text, PackDraw.Input.class);
			assertThat(input).isEqualTo(PackDraw.Input.canonical(slots, Map.of(common, pool)));
			List<UUID> skipped = json.readValue((String) record.get("skipped"), new TypeReference<List<UUID>>() {
			});
			List<UUID> replayed = draw.draw(input, (byte[]) record.get("seed"),
					id -> skipped.contains(id) ? OptionalLong.empty() : OptionalLong.of(1)).picks().stream()
					.map(PackDraw.Pick::templateId).toList();
			List<UUID> held = jdbc.queryForList(
					"SELECT template_id FROM pack_slot_item WHERE pack_id = ? ORDER BY position", UUID.class, packId);

			assertThat(held).isEqualTo(replayed).hasSize(3).doesNotHaveDuplicates().doesNotContain(soldOut);
			contents.add(held.toString());
			everSkipped.addAll(skipped);
		}
		assertThat(contents).as("the draw varies").hasSizeGreaterThan(1);
		// drawn among three of seven in about half the rounds, so 15 rounds miss it with negligible probability
		assertThat(everSkipped).containsExactly(soldOut);
		assertThat(jdbc.queryForObject("""
				SELECT count(DISTINCT input_digest) FROM pack_draw d JOIN pack p USING (pack_id) WHERE brand_id = ?
				""", Integer.class, brandId)).as("one input for all these packs").isEqualTo(1);
	}
}
