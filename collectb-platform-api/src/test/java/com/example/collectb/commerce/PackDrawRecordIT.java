package com.example.collectb.commerce;

import static org.assertj.core.api.Assertions.assertThat;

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
import com.example.collectb.adc.service.PackSelection;
import com.example.collectb.adc.service.SecurePackDraw;
import com.example.collectb.pack.PackFixtures;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** PK-22: a held pack keeps a draw record from which its contents can be reproduced. */
@SpringBootTest(properties = "collectb.commerce.hold.sweep-enabled=false")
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
	void theStoredSeedAndInputsReproduceTheContents() {
		List<UUID> commons = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			commons.add(fixtures.template(collectionId, "PUBLISHED", 20));
		}
		UUID soldOut = fixtures.template(collectionId, "PUBLISHED", 1);
		jdbc.update("UPDATE edition_serial SET status = 'RESERVED', adc_id = NULL, pack_id = ? WHERE template_id = ?",
				existingPack(soldOut), soldOut);
		List<UUID> pool = new ArrayList<>(commons);
		pool.add(soldOut);
		List<UUID> slotIds = new ArrayList<>();
		UUID definition = definition(slotIds, pool);
		List<PackDraw.DrawSlot> slots = List.of(new PackDraw.DrawSlot(slotIds.getFirst(), 3, pool));
		Set<String> contents = new HashSet<>();
		Set<UUID> everSkipped = new HashSet<>();

		for (int round = 0; round < 15; round++) {
			UUID packId = tx.execute(status -> packs.hold(definition, brandId, slots));

			Map<String, Object> record = jdbc.queryForMap("SELECT algorithm, seed, input::text AS input, "
					+ "skipped::text AS skipped FROM pack_draw WHERE pack_id = ?", packId);
			assertThat(record.get("algorithm")).isEqualTo(SecurePackDraw.ALGORITHM);
			List<PackDraw.DrawSlot> input = json.readValue((String) record.get("input"),
					new TypeReference<List<PackDraw.DrawSlot>>() {
					});
			assertThat(input).isEqualTo(slots);
			List<UUID> skipped = json.readValue((String) record.get("skipped"), new TypeReference<List<UUID>>() {
			});
			var ranking = draw.rank(input, (byte[]) record.get("seed"));
			List<UUID> replayed = PackSelection.select(input, ranking.candidates(),
					id -> skipped.contains(id) ? OptionalLong.empty() : OptionalLong.of(1)).stream()
					.map(PackSelection.Pick::templateId).toList();
			List<UUID> stored = jdbc.queryForList(
					"SELECT template_id FROM pack_slot_item WHERE pack_id = ? ORDER BY position", UUID.class, packId);

			assertThat(stored).isEqualTo(replayed).hasSize(3).doesNotHaveDuplicates().doesNotContain(soldOut);
			contents.add(stored.toString());
			everSkipped.addAll(skipped);
		}
		assertThat(contents).as("the draw varies").hasSizeGreaterThan(1);
		// ranked among the first four of seven in most rounds, so 15 rounds miss it with negligible probability
		assertThat(everSkipped).containsExactly(soldOut);
	}

	private UUID definition(List<UUID> slotIds, List<UUID> pool) {
		UUID definition = UUID.randomUUID();
		UUID slotId = UUID.randomUUID();
		UUID author = fixtures.user();
		jdbc.update("INSERT INTO pack_definition (pack_definition_id, brand_id, name, price_minor, currency, status, "
				+ "created_by_user_id, updated_by_user_id) VALUES (?, ?, 'Draw test', 499, 'USD', 'DRAFT', ?, ?)",
				definition, brandId, author, author);
		jdbc.update("INSERT INTO pack_slot (pack_slot_id, pack_definition_id, slot_order, item_count) "
				+ "VALUES (?, ?, 1, 3)", slotId, definition);
		slotIds.add(slotId);
		return definition;
	}

	/** A pack that keeps the only serial of a template, so the draw has something to skip. */
	private UUID existingPack(UUID templateId) {
		UUID definition = definition(new ArrayList<>(), List.of(templateId));
		UUID packId = UUID.randomUUID();
		jdbc.update("INSERT INTO pack (pack_id, pack_definition_id, brand_id, pack_status) VALUES (?, ?, ?, 'HELD')",
				packId, definition, brandId);
		return packId;
	}
}
