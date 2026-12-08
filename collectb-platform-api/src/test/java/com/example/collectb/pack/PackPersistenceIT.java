package com.example.collectb.pack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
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
import com.example.collectb.pack.entity.PackSlotTemplate;
import com.example.collectb.pack.model.PackDefinitionStatus;
import com.example.collectb.pack.repository.PackDefinitionRepository;
import com.example.collectb.pack.repository.PackSlotRepository;
import com.example.collectb.pack.repository.PackSlotTemplateRepository;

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
	private PackSlotTemplateRepository members;

	private UUID templateId;
	private UUID brandId;
	private UUID authorId;
	private UUID reviewerId;

	@BeforeEach
	void setUp() {
		// The development seed provides a sample template with its brand, and several users.
		var row = jdbc.queryForMap("""
				SELECT t.template_id, c.brand_id FROM collectible_template t
				JOIN collection c ON c.collection_id = t.collection_id ORDER BY t.template_id LIMIT 1
				""");
		templateId = (UUID) row.get("template_id");
		brandId = (UUID) row.get("brand_id");
		var users = jdbc.queryForList("SELECT user_id FROM platform_user ORDER BY user_id LIMIT 2", UUID.class);
		authorId = users.get(0);
		reviewerId = users.get(1);
	}

	@AfterEach
	void cleanUp() {
		jdbc.update("DELETE FROM pack_definition");
	}

	private PackDefinition savedPack() {
		return definitions.saveAndFlush(
				PackDefinition.draft(brandId, " Starter pack ", 499, "USD", null, null, authorId));
	}

	@Test
	void aPackWithItsSlotsAndPoolRoundTrips() {
		PackDefinition pack = savedPack();
		slots.saveAndFlush(PackSlot.fixedCount(pack.getPackDefinitionId(), null, 4, 2));
		PackSlot rare = slots.saveAndFlush(PackSlot.fixedCount(pack.getPackDefinitionId(), "RARE", 1, 1));
		members.saveAndFlush(PackSlotTemplate.of(rare, templateId));

		PackDefinition found = definitions.findById(pack.getPackDefinitionId()).orElseThrow();
		assertThat(found.getName()).isEqualTo("Starter pack");
		assertThat(found.getPriceMinor()).isEqualTo(499);
		assertThat(found.getCurrency()).isEqualTo("USD");
		assertThat(found.getStatus()).isEqualTo(PackDefinitionStatus.DRAFT);
		assertThat(slots.findByPackDefinitionIdOrderBySlotOrder(pack.getPackDefinitionId()))
				.extracting(PackSlot::getSlotOrder).containsExactly(1, 2);
		assertThat(members.findByPackSlotId(rare.getPackSlotId())).extracting(PackSlotTemplate::getTemplateId)
				.containsExactly(templateId);
		assertThat(definitions.findByPackDefinitionIdAndBrandId(pack.getPackDefinitionId(), UUID.randomUUID()))
				.isEmpty();
	}

	@Test
	void aTemplateAppearsOncePerPackButMayBeInSeveralPacks() {
		PackDefinition pack = savedPack();
		PackSlot first = slots.saveAndFlush(PackSlot.fixedCount(pack.getPackDefinitionId(), null, 1, 1));
		PackSlot second = slots.saveAndFlush(PackSlot.fixedCount(pack.getPackDefinitionId(), null, 1, 2));
		members.saveAndFlush(PackSlotTemplate.of(first, templateId));

		assertThatThrownBy(() -> members.saveAndFlush(PackSlotTemplate.of(first, templateId)))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> members.saveAndFlush(PackSlotTemplate.of(second, templateId)))
				.isInstanceOf(DataIntegrityViolationException.class);

		PackSlot elsewhere = slots.saveAndFlush(PackSlot.fixedCount(savedPack().getPackDefinitionId(), null, 1, 1));
		members.saveAndFlush(PackSlotTemplate.of(elsewhere, templateId));
	}

	@Test
	void aPoolRowCannotNameAnotherPacksSlotOrAnUnknownTemplate() {
		PackSlot slot = slots.saveAndFlush(PackSlot.fixedCount(savedPack().getPackDefinitionId(), null, 1, 1));
		String insert = "INSERT INTO pack_slot_template (pack_definition_id, pack_slot_id, template_id) VALUES (?, ?, ?)";

		assertThatThrownBy(() -> jdbc.update(insert, savedPack().getPackDefinitionId(), slot.getPackSlotId(),
				templateId)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update(insert, slot.getPackDefinitionId(), slot.getPackSlotId(),
				UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void theDatabaseRejectsInvalidMoneyWindowsAndSlots() {
		UUID id = savedPack().getPackDefinitionId();
		for (String change : new String[] { "price_minor = 0", "currency = 'usd'", "name = '  '",
				"sale_starts_at = now(), sale_ends_at = now()", "status = 'PAUSED'" }) {
			assertThatThrownBy(() -> jdbc.update("UPDATE pack_definition SET " + change + " WHERE pack_definition_id = ?",
					id)).as(change).isInstanceOf(DataIntegrityViolationException.class);
		}
		slots.saveAndFlush(PackSlot.fixedCount(id, null, 1, 1));
		assertThatThrownBy(() -> slots.saveAndFlush(PackSlot.fixedCount(id, null, 1, 1)))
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
		assertThatThrownBy(() -> PackDefinition.draft(brandId, " ", 1, "USD", null, null, authorId))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PackDefinition.draft(brandId, "p", 0, "USD", null, null, authorId))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PackDefinition.draft(brandId, "p", 1, "ZZZ", null, null, authorId))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PackDefinition.draft(brandId, "p", 1, "USD", now, now, authorId))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PackSlot.fixedCount(UUID.randomUUID(), null, 0, 1))
				.isInstanceOf(IllegalArgumentException.class);
	}
}
