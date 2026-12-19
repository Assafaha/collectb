package com.example.collectb.pack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.pack.entity.PackDefinition;
import com.example.collectb.pack.entity.PackSlot;
import com.example.collectb.pack.entity.PackSlotRarity;
import com.example.collectb.pack.entity.PackTemplate;
import com.example.collectb.pack.model.PackDefinitionStatus;
import com.example.collectb.pack.repository.PackDefinitionRepository;
import com.example.collectb.pack.repository.PackSlotRepository;
import com.example.collectb.pack.repository.PackSlotRarityRepository;
import com.example.collectb.pack.repository.PackTemplateRepository;

/** PK-10: the pack definition tables, their constraints, and the entities and repositories over them. */
@SpringBootTest
@Import(PostgresTestcontainerConfiguration.class)
class PackPersistenceIT {

	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private PackDefinitionRepository definitions;
	@Autowired
	private PackSlotRepository slots;
	@Autowired
	private PackSlotRarityRepository odds;
	@Autowired
	private PackTemplateRepository members;

	private UUID collectionId;
	private UUID rarityId;

	private UUID templateId;
	private UUID brandId;
	private UUID authorId;
	private UUID reviewerId;
	/** The development seed's sample packs: other tests read them, so they are left alone. */
	private java.util.List<UUID> seededPacks;

	@BeforeEach
	void setUp() {
		// The development seed provides a sample template with its brand, and several users.
		var row = jdbc.queryForMap("""
				SELECT t.template_id, t.rarity_id, c.collection_id, c.brand_id FROM collectible_template t
				JOIN collection c ON c.collection_id = t.collection_id ORDER BY t.template_id LIMIT 1
				""");
		templateId = (UUID) row.get("template_id");
		brandId = (UUID) row.get("brand_id");
		collectionId = (UUID) row.get("collection_id");
		rarityId = (UUID) row.get("rarity_id");
		var users = jdbc.queryForList("SELECT user_id FROM platform_user ORDER BY user_id LIMIT 2", UUID.class);
		seededPacks = jdbc.queryForList("SELECT pack_definition_id FROM pack_definition", UUID.class);
		authorId = users.get(0);
		reviewerId = users.get(1);
	}

	@AfterEach
	void cleanUp() {
		jdbc.query("SELECT pack_definition_id FROM pack_definition", (r, i) -> r.getObject(1, UUID.class)).stream()
				.filter(id -> !seededPacks.contains(id))
				.forEach(id -> jdbc.update("DELETE FROM pack_definition WHERE pack_definition_id = ?", id));
	}

	private PackDefinition savedPack() {
		return definitions.saveAndFlush(
				PackDefinition.draft(brandId, " Starter pack ", 499, "USD", null, null, collectionId, 5, authorId));
	}

	@Test
	void aPackWithItsSlotsOddsAndFrozenTemplatesRoundTrips() {
		PackDefinition pack = savedPack();
		slots.saveAndFlush(PackSlot.of(pack.getPackDefinitionId(), 4, 2));
		PackSlot rare = slots.saveAndFlush(PackSlot.of(pack.getPackDefinitionId(), 1, 1));
		odds.saveAndFlush(PackSlotRarity.of(rare, rarityId, 10_000));
		members.saveAndFlush(PackTemplate.of(pack.getPackDefinitionId(), templateId, rarityId));

		PackDefinition found = definitions.findById(pack.getPackDefinitionId()).orElseThrow();
		assertThat(found.getName()).isEqualTo("Starter pack");
		assertThat(found.getCollectionId()).isEqualTo(collectionId);
		assertThat(found.getCardCount()).isEqualTo(5);
		assertThat(found.getPriceMinor()).isEqualTo(499);
		assertThat(found.getCurrency()).isEqualTo("USD");
		assertThat(found.getStatus()).isEqualTo(PackDefinitionStatus.DRAFT);
		assertThat(slots.findByPackDefinitionIdOrderBySlotOrder(pack.getPackDefinitionId()))
				.extracting(PackSlot::getSlotOrder).containsExactly(1, 2);
		assertThat(odds.findByIdPackSlotIdIn(List.of(rare.getPackSlotId()))).extracting(PackSlotRarity::getWeightBp)
				.containsExactly(10_000);
		assertThat(members.findByIdPackDefinitionId(pack.getPackDefinitionId())).extracting(PackTemplate::getTemplateId)
				.containsExactly(templateId);
		assertThat(definitions.findByPackDefinitionIdAndBrandId(pack.getPackDefinitionId(), UUID.randomUUID()))
				.isEmpty();
	}

	@Test
	void aRarityAppearsOncePerSlotAndATemplateOncePerPack() {
		PackDefinition pack = savedPack();
		PackSlot slot = slots.saveAndFlush(PackSlot.of(pack.getPackDefinitionId(), 1, 1));
		odds.saveAndFlush(PackSlotRarity.of(slot, rarityId, 5_000));
		members.saveAndFlush(PackTemplate.of(pack.getPackDefinitionId(), templateId, rarityId));

		assertThatThrownBy(() -> odds.saveAndFlush(PackSlotRarity.of(slot, rarityId, 5_000)))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> members.saveAndFlush(PackTemplate.of(pack.getPackDefinitionId(), templateId, rarityId)))
				.isInstanceOf(DataIntegrityViolationException.class);
		for (int weight : new int[] {0, 10_001}) {
			assertThatThrownBy(() -> jdbc.update("UPDATE pack_slot_rarity SET weight_bp = ? WHERE pack_slot_id = ?",
					weight, slot.getPackSlotId())).isInstanceOf(DataIntegrityViolationException.class);
		}
		assertThatThrownBy(() -> jdbc.update("DELETE FROM rarity WHERE rarity_id = ?", rarityId))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void theDatabaseRejectsInvalidMoneyWindowsAndSlots() {
		UUID id = savedPack().getPackDefinitionId();
		for (String change : new String[] { "price_minor = 0", "card_count = 0", "collection_id = gen_random_uuid()", "currency = 'usd'", "name = '  '",
				"sale_starts_at = now(), sale_ends_at = now()", "status = 'PAUSED'" }) {
			assertThatThrownBy(() -> jdbc.update("UPDATE pack_definition SET " + change + " WHERE pack_definition_id = ?",
					id)).as(change).isInstanceOf(DataIntegrityViolationException.class);
		}
		slots.saveAndFlush(PackSlot.of(id, 1, 1));
		assertThatThrownBy(() -> slots.saveAndFlush(PackSlot.of(id, 1, 1)))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update(
				"INSERT INTO pack_slot (pack_definition_id, item_count, slot_order) VALUES (?, 0, 2)", id))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void reviewStateAndItsActorsMustAgree() {
		UUID id = savedPack().getPackDefinitionId();
		String approve = """
				UPDATE pack_definition SET status = 'APPROVED', approved_by_user_id = ?, approved_at = now()
				WHERE pack_definition_id = ?
				""";
		assertThatThrownBy(() -> jdbc.update("UPDATE pack_definition SET status = 'APPROVED' WHERE pack_definition_id = ?",
				id)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update(approve, authorId, id))
				.isInstanceOf(DataIntegrityViolationException.class);

		jdbc.update(approve, reviewerId, id);

		assertThatThrownBy(() -> jdbc.update("UPDATE pack_definition SET status = 'PUBLISHED' WHERE pack_definition_id = ?",
				id)).isInstanceOf(DataIntegrityViolationException.class);
		jdbc.update("""
				UPDATE pack_definition SET status = 'PUBLISHED', published_by_user_id = ?, published_at = now()
				WHERE pack_definition_id = ?
				""", reviewerId, id);
	}

	@Test
	void theFactoriesRejectInvalidInput() {
		Instant now = Instant.now();
		assertThatThrownBy(() -> draft(" ", 1, "USD", null, null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> draft("p", 0, "USD", null, null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> draft("p", 1, "ZZZ", null, null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> draft("p", 1, "USD", now, now)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PackDefinition.draft(brandId, "p", 1, "USD", null, null, null, 1, authorId))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PackSlot.of(UUID.randomUUID(), 0, 1))
				.isInstanceOf(IllegalArgumentException.class);
	}

	private PackDefinition draft(String name, long price, String currency, Instant starts, Instant ends) {
		return PackDefinition.draft(brandId, name, price, currency, starts, ends, collectionId, 1, authorId);
	}
}
