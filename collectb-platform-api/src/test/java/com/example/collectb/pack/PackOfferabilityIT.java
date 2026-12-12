package com.example.collectb.pack;

import static com.example.collectb.pack.service.PackOfferabilityService.Offerability.BRAND_INACTIVE;
import static com.example.collectb.pack.service.PackOfferabilityService.Offerability.NOT_PUBLISHED;
import static com.example.collectb.pack.service.PackOfferabilityService.Offerability.OFFERABLE;
import static com.example.collectb.pack.service.PackOfferabilityService.Offerability.OUTSIDE_SALE_WINDOW;
import static com.example.collectb.pack.service.PackOfferabilityService.Offerability.SOLD_OUT;
import static com.example.collectb.pack.service.PackOfferabilityService.Offerability.TEMPLATE_UNAVAILABLE;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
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
import com.example.collectb.pack.service.PackOfferabilityService;

/** PK-20: a pack is offered only if every slot can be filled right now. */
@SpringBootTest
@Import(PostgresTestcontainerConfiguration.class)
class PackOfferabilityIT {

	@Autowired
	private PackOfferabilityService offers;
	@Autowired
	private EditionAllocationService editions;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private TransactionTemplate tx;

	private PackFixtures fixtures;
	private UUID brandId;
	private UUID collectionId;
	private final List<UUID> heldAdcs = new ArrayList<>();
	private UUID collectorId;

	@BeforeEach
	void setUp() {
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		collectionId = fixtures.collection(brandId, "PUBLISHED");
	}

	@AfterEach
	void cleanUp() {
		for (UUID adcId : heldAdcs) {
			jdbc.update("UPDATE edition_serial SET adc_id = NULL, status = 'FREE' WHERE adc_id = ?", adcId);
			jdbc.update("DELETE FROM adc WHERE adc_id = ?", adcId);
		}
		heldAdcs.clear();
		if (collectorId != null) {
			jdbc.update("DELETE FROM collector WHERE collector_id = ?", collectorId);
		}
		fixtures.cleanUp();
	}

	private UUID template(int stock) {
		return fixtures.template(collectionId, "PUBLISHED", stock);
	}

	private record Slot(int cards, UUID... pool) {
	}

	private UUID pack(String status, Instant starts, Instant ends, Slot... slots) {
		UUID packId = UUID.randomUUID();
		UUID author = fixtures.user();
		boolean approved = List.of("APPROVED", "PUBLISHED", "RETIRED").contains(status);
		boolean publishedState = List.of("PUBLISHED", "RETIRED").contains(status);
		UUID reviewer = approved ? fixtures.user() : null;
		Timestamp now = Timestamp.from(Instant.now());
		// the table insists that the approval, publication and retirement columns match the status
		jdbc.update("""
				INSERT INTO pack_definition (pack_definition_id, brand_id, name, price_minor, currency,
					sale_starts_at, sale_ends_at, status, created_by_user_id, updated_by_user_id,
					approved_by_user_id, approved_at, published_by_user_id, published_at,
					retired_by_user_id, retired_at)
				VALUES (?, ?, 'Offer test', 499, 'USD', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				""", packId, brandId, timestamp(starts), timestamp(ends), status, author, author,
				reviewer, approved ? now : null,
				publishedState ? reviewer : null, publishedState ? now : null,
				"RETIRED".equals(status) ? reviewer : null, "RETIRED".equals(status) ? now : null);
		int order = 1;
		for (Slot slot : slots) {
			UUID slotId = UUID.randomUUID();
			jdbc.update("""
					INSERT INTO pack_slot (pack_slot_id, pack_definition_id, slot_order, item_count)
					VALUES (?, ?, ?, ?)
					""", slotId, packId, order++, slot.cards());
			for (UUID templateId : slot.pool()) {
				jdbc.update("""
						INSERT INTO pack_slot_template (pack_slot_id, pack_definition_id, template_id)
						VALUES (?, ?, ?)
						""", slotId, packId, templateId);
			}
		}
		return packId;
	}

	private static Timestamp timestamp(Instant instant) {
		return instant == null ? null : Timestamp.from(instant);
	}

	private UUID published(Slot... slots) {
		return pack("PUBLISHED", null, null, slots);
	}

	/** Takes one serial the way a checkout hold will: claim, pending ADC, attach. */
	private UUID hold(UUID templateId) {
		if (collectorId == null) {
			collectorId = UUID.randomUUID();
			jdbc.update("INSERT INTO collector (collector_id, user_id, display_name) VALUES (?, ?, 'Offer test')", collectorId, fixtures.user());
		}
		UUID adcId = tx.execute(status -> {
			long serial = editions.claim(templateId);
			UUID id = UUID.randomUUID();
			jdbc.update("""
					INSERT INTO adc (adc_id, template_id, brand_id, initial_collector_id, serial)
					VALUES (?, ?, ?, ?, ?)
					""", id, templateId, brandId, collectorId, serial);
			editions.attach(templateId, serial, id);
			return id;
		});
		heldAdcs.add(adcId);
		return adcId;
	}

	@Test
	void offersAPublishedPackWithStockInEverySlot() {
		UUID packId = published(new Slot(1, template(3)), new Slot(2, template(1), template(1)));

		assertThat(offers.evaluate(packId)).isEqualTo(OFFERABLE);
		assertThat(offers.listOfferable()).contains(packId);
	}

	@Test
	void oneExhaustedSlotPoolHidesTheWholePack() {
		UUID sold = template(1);
		UUID packId = published(new Slot(1, template(3)), new Slot(1, sold));
		UUID adcId = hold(sold);
		tx.executeWithoutResult(status -> editions.confirm(adcId));

		assertThat(offers.evaluate(packId)).isEqualTo(SOLD_OUT);
		assertThat(offers.listOfferable()).doesNotContain(packId);
	}

	@Test
	void aSlotStaysFillableWhileEnoughTemplatesHaveStock() {
		UUID first = template(1);
		UUID second = template(1);
		UUID packId = published(new Slot(2, first, second, template(0)));
		assertThat(offers.evaluate(packId)).isEqualTo(OFFERABLE);

		hold(first);

		assertThat(offers.evaluate(packId)).isEqualTo(SOLD_OUT);
	}

	@Test
	void activeHoldsReduceAvailabilityAndAReleaseRestoresIt() {
		UUID only = template(2);
		UUID packId = published(new Slot(1, only));

		hold(only);
		assertThat(offers.evaluate(packId)).isEqualTo(OFFERABLE);
		UUID last = hold(only);
		assertThat(offers.evaluate(packId)).isEqualTo(SOLD_OUT);

		tx.executeWithoutResult(status -> editions.release(last));
		assertThat(offers.evaluate(packId)).isEqualTo(OFFERABLE);
	}

	@Test
	void aUsedUpCounterEditionIsSoldOut() {
		UUID counted = template(0);
		editions.provisionCounter(counted, 1L);
		UUID packId = published(new Slot(1, counted));
		assertThat(offers.evaluate(packId)).isEqualTo(OFFERABLE);

		tx.executeWithoutResult(status -> editions.claim(counted));

		assertThat(offers.evaluate(packId)).isEqualTo(SOLD_OUT);
	}

	@Test
	void aRetiredTemplateHidesThePackEvenWithSpares() {
		UUID retired = template(3);
		UUID packId = published(new Slot(1, retired, template(3)));

		jdbc.update("UPDATE collectible_template SET publish_status = 'RETIRED' WHERE template_id = ?", retired);

		assertThat(offers.evaluate(packId)).isEqualTo(TEMPLATE_UNAVAILABLE);
		assertThat(offers.listOfferable()).doesNotContain(packId);
	}

	@Test
	void anUnpublishedCollectionHidesThePack() {
		UUID packId = published(new Slot(1, template(3)));

		jdbc.update("UPDATE collection SET release_status = 'RETIRED' WHERE collection_id = ?", collectionId);

		assertThat(offers.evaluate(packId)).isEqualTo(TEMPLATE_UNAVAILABLE);
	}

	@Test
	void theSaleWindowMustBeOpen() {
		Instant now = Instant.now();
		UUID template = template(3);
		UUID early = pack("PUBLISHED", now.plus(1, ChronoUnit.DAYS), null, new Slot(1, template));
		UUID over = pack("PUBLISHED", null, now.minus(1, ChronoUnit.MINUTES), new Slot(1, template));
		UUID open = pack("PUBLISHED", now.minus(1, ChronoUnit.DAYS), now.plus(1, ChronoUnit.DAYS),
				new Slot(1, template));

		assertThat(offers.evaluate(early)).isEqualTo(OUTSIDE_SALE_WINDOW);
		assertThat(offers.evaluate(over)).isEqualTo(OUTSIDE_SALE_WINDOW);
		assertThat(offers.listOfferable()).contains(open).doesNotContain(early, over);
	}

	@Test
	void aBrandWithoutAnActiveLicenceOffersNothing() {
		UUID packId = published(new Slot(1, template(3)));

		jdbc.update("UPDATE brand SET license_status = 'SUSPENDED' WHERE brand_id = ?", brandId);

		assertThat(offers.evaluate(packId)).isEqualTo(BRAND_INACTIVE);
		assertThat(offers.listOfferable()).doesNotContain(packId);
	}

	@Test
	void onlyPublishedPacksAreOffered() {
		UUID template = template(3);
		for (String status : List.of("DRAFT", "READY_FOR_REVIEW", "APPROVED", "RETIRED")) {
			UUID packId = pack(status, null, null, new Slot(1, template));

			assertThat(offers.evaluate(packId)).as(status).isEqualTo(NOT_PUBLISHED);
			assertThat(offers.listOfferable()).doesNotContain(packId);
		}
		assertThat(offers.evaluate(UUID.randomUUID())).isEqualTo(NOT_PUBLISHED);
	}
}
