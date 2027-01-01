package com.example.collectb.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.OwnerJdbc;
import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.adc.service.PackDraw;
import com.example.collectb.adc.service.PackDrawSeal;
import com.example.collectb.adc.service.PackHoldService;
import com.example.collectb.adc.service.PackIntegrityException;
import com.example.collectb.adc.service.PackIntegrityException.Reason;
import com.example.collectb.adc.service.SealedPackReader;
import com.example.collectb.adc.service.SecurePackDraw;
import com.example.collectb.pack.PackFixtures;
import com.example.collectb.pack.PackRecordForger;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** PK-23: a held pack that was changed in the database is rejected, and the application cannot change its records. */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false", "collectb.pack-mint.enabled=false" })
@Import(PostgresTestcontainerConfiguration.class)
class PackSealIT {

	@Autowired
	private PackHoldService packs;
	@Autowired
	private SealedPackReader sealed;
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

	private final UUID orderId = UUID.randomUUID();
	private final UUID buyerId = UUID.randomUUID();
	private PackFixtures fixtures;
	private UUID brandId;
	private UUID collectionId;
	private UUID common;
	private UUID definition;
	private final List<UUID> pool = new ArrayList<>();
	private List<PackDraw.DrawSlot> slots;

	@BeforeEach
	void setUp() {
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		collectionId = fixtures.collection(brandId, "PUBLISHED");
		common = fixtures.rarity(brandId, "Common");
		pool.clear();
		for (int i = 0; i < 6; i++) {
			pool.add(fixtures.template(collectionId, "PUBLISHED", 20));
		}
		definition = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null,
				new PackFixtures.Slot(3, pool.toArray(UUID[]::new)));
		UUID slotId = jdbc.queryForObject("SELECT pack_slot_id FROM pack_slot WHERE pack_definition_id = ?",
				UUID.class, definition);
		slots = List.of(new PackDraw.DrawSlot(slotId, 3, List.of(new PackDraw.Option(common, 10_000))));
	}

	@AfterEach
	void cleanUp() {
		fixtures.cleanUp();
	}

	private UUID hold() {
		return tx.execute(status -> packs.hold(orderId, buyerId, definition, brandId, slots, Map.of(common, pool)));
	}

	private List<PackDrawSeal.Item> verify(UUID packId) {
		return tx.execute(status -> sealed.verifiedContents(packId, orderId, buyerId));
	}

	private void assertRejected(UUID packId, Reason reason) {
		assertThatThrownBy(() -> verify(packId)).isInstanceOfSatisfying(PackIntegrityException.class,
				ex -> assertThat(ex.reason()).isEqualTo(reason));
	}

	private List<UUID> held(UUID packId) {
		return jdbc.queryForList("SELECT template_id FROM pack_slot_item WHERE pack_id = ? ORDER BY position",
				UUID.class, packId);
	}

	@Test
	void anUntouchedPackVerifiesWhileHeldAndAfterRelease() {
		UUID packId = hold();

		assertThat(verify(packId)).extracting(PackDrawSeal.Item::templateId).isEqualTo(held(packId));
		tx.executeWithoutResult(status -> packs.release(packId));
		assertThat(verify(packId)).hasSize(3);
	}

	@Test
	void anyChangeToTheRecordOrTheItemsIsRejected() throws Exception {
		UUID otherDefinition = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null,
				new PackFixtures.Slot(1, pool.get(0)));
		String forgedInput = "{\"forged\":\"" + UUID.randomUUID() + "\"}";
		byte[] forgedDigest = sha256(forgedInput);
		jdbc.update("INSERT INTO pack_draw_input (input_digest, input) VALUES (?, ?)", forgedDigest, forgedInput);
		String digest = java.util.HexFormat.of().formatHex(forgedDigest);
		record Forgery(Reason reason, List<String> sql) {
		}
		List<java.util.function.Function<UUID, Forgery>> forgeries = new ArrayList<>();
		java.util.function.BiConsumer<Reason, List<String>> forge = (reason, sql) -> forgeries.add(id -> new Forgery(
				reason, sql.stream().map(s -> s.replace("$pack", "'" + id + "'")).toList()));
		String where = " WHERE pack_id = $pack";
		forge.accept(Reason.MISMATCH, List.of("UPDATE pack_slot_item SET serial = serial + 1" + where
				+ " AND position = 1"));
		forge.accept(Reason.MISMATCH, List.of("UPDATE pack_slot_item SET template_id = (SELECT template_id FROM "
				+ "pack_template WHERE pack_definition_id = '" + definition + "' AND template_id NOT IN (SELECT "
				+ "template_id FROM pack_slot_item" + where + ") LIMIT 1)" + where + " AND position = 1"));
		forge.accept(Reason.MISMATCH, List.of("UPDATE pack_slot_item SET position = 100" + where + " AND position = 1",
				"UPDATE pack_slot_item SET position = 1" + where + " AND position = 2",
				"UPDATE pack_slot_item SET position = 2" + where + " AND position = 100"));
		forge.accept(Reason.MISMATCH, List.of("DELETE FROM pack_slot_item" + where + " AND position = 3"));
		forge.accept(Reason.MISMATCH, List.of("INSERT INTO pack_slot_item SELECT pack_id, 4, pack_slot_id, "
				+ "(SELECT template_id FROM pack_template WHERE pack_definition_id = '" + definition
				+ "' AND template_id NOT IN (SELECT template_id FROM pack_slot_item" + where + ") LIMIT 1), serial "
				+ "FROM pack_slot_item" + where + " AND position = 1"));
		forge.accept(Reason.MISMATCH, List.of("UPDATE pack_draw SET seed = decode(repeat('00', 32), 'hex')" + where));
		forge.accept(Reason.MISMATCH, List.of("UPDATE pack_draw SET algorithm = 'other'" + where));
		forge.accept(Reason.MISMATCH, List.of("UPDATE pack_draw SET skipped = '[\"" + pool.get(0) + "\"]'" + where));
		forge.accept(Reason.MALFORMED, List.of("UPDATE pack_draw SET skipped = '{}'" + where));
		forge.accept(Reason.MISMATCH,
				List.of("UPDATE pack_draw SET mac = decode(repeat('00', 32), 'hex')" + where));
		forge.accept(Reason.UNKNOWN_KEY, List.of("UPDATE pack_draw SET mac_key_id = 'other'" + where));
		forge.accept(Reason.MISMATCH, List.of("UPDATE pack_draw SET input_digest = decode('" + digest + "', 'hex')"
				+ where));
		forge.accept(Reason.MISMATCH, List.of("UPDATE pack SET pack_definition_id = '" + otherDefinition + "'"
				+ where));
		forge.accept(Reason.RECORD_MISSING, List.of("DELETE FROM pack_draw" + where));

		for (var forgery : forgeries) {
			UUID packId = hold();
			Forgery forged = forgery.apply(packId);
			PackRecordForger.run(jdbc, forged.sql().toArray(String[]::new));
			assertThatThrownBy(() -> verify(packId)).as(forged.sql().toString())
					.isInstanceOfSatisfying(PackIntegrityException.class,
							ex -> assertThat(ex.reason()).isEqualTo(forged.reason()));
		}
	}

	@Test
	void aForgeryThatReplaysCleanlyIsStillRejected() throws Exception {
		UUID packId = hold();
		List<UUID> original = held(packId);
		Map<String, Object> record = jdbc.queryForMap("""
				SELECT d.seed, i.input FROM pack_draw d JOIN pack_draw_input i USING (input_digest) WHERE pack_id = ?
				""", packId);
		PackDraw.Input input = json.readValue((String) record.get("input"), PackDraw.Input.class);
		// claim that the first card drawn had no copies left, and take what the draw would then have given
		List<UUID> skipped = List.of(original.get(0));
		PackDraw.Result replay = draw.draw(input, (byte[]) record.get("seed"),
				id -> skipped.contains(id) ? OptionalLong.empty() : OptionalLong.of(1));
		List<UUID> forged = replay.picks().stream().map(PackDraw.Pick::templateId).toList();
		assertThat(forged).isNotEqualTo(original);

		List<String> sql = new ArrayList<>();
		sql.add("DELETE FROM pack_slot_item WHERE pack_id = '" + packId + "'");
		for (int i = 0; i < replay.picks().size(); i++) {
			PackDraw.Pick pick = replay.picks().get(i);
			sql.add("INSERT INTO pack_slot_item (pack_id, position, pack_slot_id, template_id, serial) VALUES ('"
					+ packId + "', " + (i + 1) + ", '" + pick.packSlotId() + "', '" + pick.templateId() + "', 1)");
		}
		sql.add("UPDATE pack_draw SET skipped = '" + json.writeValueAsString(replay.skipped()) + "' WHERE pack_id = '"
				+ packId + "'");
		PackRecordForger.run(jdbc, sql.toArray(String[]::new));

		// the rows agree with each other perfectly
		List<UUID> stored = json.readValue(jdbc.queryForObject(
				"SELECT skipped::text FROM pack_draw WHERE pack_id = ?", String.class, packId),
				new TypeReference<List<UUID>>() {
				});
		assertThat(held(packId)).isEqualTo(draw.draw(input, (byte[]) record.get("seed"),
				id -> stored.contains(id) ? OptionalLong.empty() : OptionalLong.of(1)).picks().stream()
				.map(PackDraw.Pick::templateId).toList());
		assertRejected(packId, Reason.MISMATCH);
	}

	@Test
	void oneGenuinePackCannotStandInForAnother() {
		UUID genuine = hold();
		UUID target = hold();

		PackRecordForger.run(jdbc, "DELETE FROM pack_slot_item WHERE pack_id = '" + target + "'",
				"INSERT INTO pack_slot_item SELECT '" + target + "', position, pack_slot_id, template_id, serial "
						+ "FROM pack_slot_item WHERE pack_id = '" + genuine + "'",
				"DELETE FROM pack_draw WHERE pack_id = '" + target + "'",
				"INSERT INTO pack_draw SELECT '" + target + "', algorithm, seed, input_digest, skipped, mac_key_id, "
						+ "mac, created_at FROM pack_draw WHERE pack_id = '" + genuine + "'");

		assertRejected(target, Reason.MISMATCH);
	}

	@Test
	void ordinaryStatementsCannotChangeOrRemoveTheRecords() {
		UUID packId = hold();

		for (String sql : List.of("UPDATE pack_draw SET algorithm = 'x'", "UPDATE pack_slot_item SET serial = 2",
				"UPDATE pack_draw_input SET input = 'x'", "DELETE FROM pack_draw", "DELETE FROM pack_slot_item",
				"DELETE FROM pack_draw_input", "TRUNCATE pack_draw", "TRUNCATE pack_slot_item CASCADE",
				"TRUNCATE pack_draw_input CASCADE")) {
			assertThatThrownBy(() -> OwnerJdbc.of(jdbc).execute(sql)).as(sql).hasMessageContaining("written once");
		}
		assertThatThrownBy(() -> jdbc.update("DELETE FROM pack WHERE pack_id = ?", packId))
				.hasMessageContaining("fk_pack_");
		assertThat(verify(packId)).hasSize(3);
	}

	@Test
	void aGenuinePackCannotServeAnotherOrderOrBuyer() {
		UUID packId = hold();

		for (UUID[] other : new UUID[][] { { UUID.randomUUID(), buyerId }, { orderId, UUID.randomUUID() } }) {
			assertThatThrownBy(() -> tx.execute(status -> sealed.verifiedContents(packId, other[0], other[1])))
					.isInstanceOfSatisfying(PackIntegrityException.class,
							ex -> assertThat(ex.reason()).isEqualTo(Reason.MISMATCH));
		}
	}

	@Test
	void anInputCannotBePlantedUnderAnotherInputsDigest() throws Exception {
		byte[] digest = sha256(json.writeValueAsString(PackDraw.Input.canonical(slots, Map.of(common, pool))));

		assertThatThrownBy(
				() -> jdbc.update("INSERT INTO pack_draw_input (input_digest, input) VALUES (?, 'planted')", digest))
				.hasMessageContaining("ck_pack_draw_input_content");
		assertThat(verify(hold())).hasSize(3);
	}

	private static byte[] sha256(String value) throws Exception {
		return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
	}
}
