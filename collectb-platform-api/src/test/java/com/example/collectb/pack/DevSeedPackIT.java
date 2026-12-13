package com.example.collectb.pack;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.pack.service.PackContent;
import com.example.collectb.pack.service.PackContentValidator;
import com.example.collectb.pack.service.PackOfferabilityService;
import com.example.collectb.pack.service.PackOfferabilityService.Offerability;

/** The development sample packs (014-seed-pack-demo.xml) obey the same rules as packs made in the portal. */
@SpringBootTest
@Import(PostgresTestcontainerConfiguration.class)
class DevSeedPackIT {

	private static final UUID BRAND = UUID.fromString("11111111-1111-1111-1111-111111111111");

	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private PackContentValidator validator;
	@Autowired
	private PackOfferabilityService offers;

	private static UUID pack(int number) {
		return UUID.fromString("77777777-0000-0000-0000-%012d".formatted(number));
	}

	private PackContent content(UUID id) {
		var slots = jdbc.query("SELECT pack_slot_id, item_count FROM pack_slot WHERE pack_definition_id = ? ORDER BY slot_order",
				(slot, i) -> new PackContent.Slot(slot.getInt(2), jdbc.query(
						"SELECT rarity_id, weight_bp FROM pack_slot_rarity WHERE pack_slot_id = ?",
						(odds, j) -> new PackContent.Option(odds.getObject(1, UUID.class), odds.getInt(2)),
						slot.getObject(1, UUID.class))),
				id);
		return jdbc.queryForObject("SELECT collection_id, card_count, currency FROM pack_definition WHERE pack_definition_id = ?",
				(row, i) -> new PackContent("seed", 100, row.getString(3), null, null,
						row.getObject(1, UUID.class), row.getInt(2), slots),
				id);
	}

	@Test
	void everySamplePackPassesTheContentRules() {
		for (int number = 1; number <= 11; number++) {
			validator.validate(BRAND, content(pack(number)));
		}
	}

	@Test
	void publishedSamplePacksAreOnSaleExceptTheOneStillToCome() {
		for (int number = 1; number <= 7; number++) {
			assertThat(offers.evaluate(pack(number))).as("pack " + number).isEqualTo(Offerability.OFFERABLE);
		}
		assertThat(offers.evaluate(pack(8))).isEqualTo(Offerability.OUTSIDE_SALE_WINDOW);
		for (int number = 9; number <= 11; number++) {
			assertThat(offers.evaluate(pack(number))).isEqualTo(Offerability.NOT_PUBLISHED);
		}
	}
}
