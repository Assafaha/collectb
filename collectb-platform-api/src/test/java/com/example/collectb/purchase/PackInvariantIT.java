package com.example.collectb.purchase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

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
import org.springframework.test.web.servlet.ResultActions;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.commerce.mock.MockPaymentProvider;
import com.example.collectb.commerce.service.CheckoutHoldService;
import com.example.collectb.commerce.service.PurchaseService;
import com.example.collectb.commerce.service.RawProviderEvent;
import com.example.collectb.pack.PackFixtures;
import com.example.collectb.pack.PackFixtures.Slot;
import com.example.collectb.pack.PackRecordForger;

/**
 * PK-52: the epic's rules that need more than one feature at once. The rest each have their test next to the feature;
 * the design document maps every rule to one.
 */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.commerce.purchase.recovery-enabled=false", "collectb.commerce.reconciliation.enabled=false", "collectb.pack-mint.enabled=false", "collectb.pack-transfer.enabled=false" })
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class PackInvariantIT {

	private static final String ORDERS = "/api/v1/collectors/me/orders";
	private static final String PACKS = "/api/v1/collectors/me/packs";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private EditionAllocationService editions;
	@Autowired
	private PurchaseService purchases;
	@Autowired
	private CheckoutHoldService holds;
	@Autowired
	private MockPaymentProvider provider;

	private record Collector(String token, UUID collectorId) {
	}

	private PackFixtures fixtures;
	private UUID brandId;
	private UUID definition;
	private List<UUID> templates;
	private Collector alice;
	private Collector bob;

	@BeforeEach
	void setUp() throws Exception {
		provider.reset();
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		UUID collectionId = fixtures.collection(brandId, "PUBLISHED");
		jdbc.update("""
				INSERT INTO brand_commercial_terms (terms_id, brand_id, effective_from, hold_minutes, platform_fee_bps,
					payout_schedule, payout_currency, minimum_payout_minor, reserve_days, created_by_user_id, created_at)
				VALUES (?, ?, now() - interval '1 day', 25, 750, 'MONTHLY', 'USD', 1000, 14, ?, now())
				""", UUID.randomUUID(), brandId, fixtures.user());
		templates = IntStream.range(0, 4).mapToObj(i -> fixtures.template(collectionId, "PUBLISHED", 9)).toList();
		definition = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null,
				new Slot(3, templates.toArray(UUID[]::new)));
		alice = registerCollector();
		bob = registerCollector();
	}

	@AfterEach
	void cleanUp() {
		String packs = "(SELECT pack_id FROM pack WHERE brand_id = '" + brandId + "')";
		String adcs = "(SELECT adc_id FROM adc WHERE brand_id = '" + brandId + "')";
		String sales = "(SELECT transaction_id FROM transaction WHERE brand_id = '" + brandId + "')";
		jdbc.update("DELETE FROM outbox_event WHERE aggregate_id IN " + packs);
		PackRecordForger.run(jdbc, "DELETE FROM pack_adc WHERE pack_id IN " + packs);
		PackRecordForger.run(jdbc, "DELETE FROM pack_transfer WHERE pack_id IN " + packs);
		PackRecordForger.run(jdbc, "DELETE FROM pack_refund WHERE pack_id IN " + packs,
				"DELETE FROM pack_void WHERE pack_id IN " + packs);
		jdbc.update("DELETE FROM ownership_record WHERE adc_id IN " + adcs);
		templates.forEach(t -> jdbc.update("DELETE FROM edition_serial WHERE template_id = ?", t));
		jdbc.update("DELETE FROM adc WHERE brand_id = ?", brandId);
		PackRecordForger.run(jdbc,
				"DELETE FROM brand_payout_batch_item WHERE batch_id IN (SELECT batch_id FROM brand_payout_batch "
						+ "WHERE brand_id = '" + brandId + "')",
				"DELETE FROM brand_payout_batch WHERE brand_id = '" + brandId + "'",
				"DELETE FROM brand_payout_accrual WHERE brand_id = '" + brandId + "'");
		jdbc.update("DELETE FROM purchase_order WHERE brand_id = ?", brandId);
		jdbc.update("DELETE FROM payment_webhook_event WHERE attempt_id IN "
				+ "(SELECT attempt_id FROM payment_attempt WHERE transaction_id IN " + sales + ")");
		jdbc.update("DELETE FROM payment_attempt WHERE transaction_id IN " + sales);
		jdbc.update("DELETE FROM settlement_record WHERE transaction_id IN " + sales);
		jdbc.update("DELETE FROM transaction WHERE brand_id = ?", brandId);
		jdbc.update("DELETE FROM brand_commercial_terms WHERE brand_id = ?", brandId);
		fixtures.cleanUp();
	}

	@Test
	void noResponseShowsWhatIsInASealedPack() throws Exception {
		List<String> seen = new ArrayList<>();
		String held = body(alice, post(ORDERS).header("Idempotency-Key", "key-1")
				.contentType(MediaType.APPLICATION_JSON).content("{\"packDefinitionId\":\"" + definition + "\"}"), 201);
		seen.add(held);
		UUID orderId = orderIdOf(held);
		UUID packId = packOf(orderId);
		seen.add(body(alice, post(ORDERS + "/" + orderId + "/pay"), 200));
		deliver();

		seen.add(body(alice, get(ORDERS + "/" + orderId), 200));
		seen.add(body(alice, post(ORDERS + "/" + orderId + "/pay"), 200));
		seen.add(body(alice, post(ORDERS + "/" + orderId + "/cancel"), 409));
		String mine = body(alice, get(PACKS), 200);
		assertThat(mine).contains(packId.toString());
		seen.add(mine);
		seen.add(body(bob, get(PACKS), 200));
		for (Collector collector : new Collector[] { alice, bob }) {
			seen.add(body(collector, get(PACKS + "/opened"), 200));
			seen.add(body(collector, get("/api/v1/collectors/me/adcs"), 200));
		}
		// not confirmed yet for its holder, and not there for anyone else
		seen.add(body(alice, post(PACKS + "/" + packId + "/open"), 409));
		seen.add(body(bob, post(PACKS + "/" + packId + "/open"), 404));
		seen.add(body(bob, get(ORDERS + "/" + orderId), 404));
		seen.add(body(alice, post(PACKS + "/" + packId + "/transfer").header("Idempotency-Key", "move-1")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"recipientCollectorId\":\"" + bob.collectorId() + "\"}"), 409));
		jdbc.update("""
				UPDATE adc SET mint_status = 'CONFIRMED', issuance_status = 'ISSUED', issued_at = now()
				WHERE adc_id IN (SELECT adc_id FROM pack_adc WHERE pack_id = ?)
				""", packId);
		seen.add(body(alice, post(PACKS + "/" + packId + "/transfer").header("Idempotency-Key", "move-1")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"recipientCollectorId\":\"" + bob.collectorId() + "\"}"), 200));
		String received = body(bob, get(PACKS), 200);
		assertThat(received).contains(packId.toString());
		seen.add(received);
		seen.add(body(bob, get("/api/v1/collectors/me/adcs"), 200));

		Collector admin = new Collector(login("padmin@example.com", "abc123"), null);
		seen.add(body(admin, get("/api/v1/brands/" + brandId + "/payout-ledger"), 200));
		// a transferred pack is not refunded, and the refusal names no card either
		seen.add(body(admin, refund(packId), 409));

		for (String response : seen) {
			assertThat(response).doesNotContain("templateId", "adcId", "serial", "rarity");
		}
		assertShowsNothingOf(packId, seen);
		// the public list gives the pool's odds by rarity, so only the ids could tell what was drawn
		assertShowsNothingOf(packId, List.of(mockMvc.perform(get("/api/v1/catalog/packs")).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString()));

		// a refund that goes through does not name what it voids
		String second = body(alice, post(ORDERS).header("Idempotency-Key", "key-2")
				.contentType(MediaType.APPLICATION_JSON).content("{\"packDefinitionId\":\"" + definition + "\"}"), 201);
		UUID secondOrder = orderIdOf(second);
		UUID secondPack = packOf(secondOrder);
		body(alice, post(ORDERS + "/" + secondOrder + "/pay"), 200);
		deliver();
		List<UUID> voided = cardsOf(secondPack);
		List<String> voidedTemplates = templatesOf(secondPack);
		String refunded = body(admin, refund(secondPack), 200);
		assertThat(voided).hasSize(3);
		voided.forEach(card -> assertThat(refunded).doesNotContain(card.toString()));
		voidedTemplates.forEach(template -> assertThat(refunded).doesNotContain(template));
	}

	private void assertShowsNothingOf(UUID packId, List<String> responses) {
		List<UUID> cards = cardsOf(packId);
		List<String> drawn = templatesOf(packId);
		assertThat(cards).hasSize(3);
		for (String response : responses) {
			cards.forEach(card -> assertThat(response).doesNotContain(card.toString()));
			drawn.forEach(template -> assertThat(response).doesNotContain(template));
		}
	}

	private List<UUID> cardsOf(UUID packId) {
		return jdbc.queryForList("SELECT adc_id FROM pack_adc WHERE pack_id = ?", UUID.class, packId);
	}

	private List<String> templatesOf(UUID packId) {
		return jdbc.queryForList(
				"SELECT a.template_id::text FROM pack_adc p JOIN adc a ON a.adc_id = p.adc_id WHERE p.pack_id = ?",
				String.class, packId);
	}

	private UUID packOf(UUID orderId) {
		return jdbc.queryForObject("SELECT pack_id FROM purchase_order WHERE order_id = ?", UUID.class, orderId);
	}

	private static UUID orderIdOf(String body) {
		return UUID.fromString(body.split("\"orderId\":\"")[1].split("\"")[0]);
	}

	private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder refund(UUID packId) {
		return post("/api/v1/admin/packs/" + packId + "/refund").contentType(MediaType.APPLICATION_JSON)
				.content("{\"reason\":\"test\"}");
	}

	@Test
	void noPackHoldsTheSameCardTwice() throws Exception {
		for (int i = 0; i < 3; i++) {
			checkout(alice, "key-" + i);
		}

		assertThat(jdbc.queryForList("""
				SELECT count(DISTINCT i.template_id) FROM pack_slot_item i JOIN pack p ON p.pack_id = i.pack_id
				WHERE p.brand_id = ? GROUP BY i.pack_id
				""", Integer.class, brandId)).containsExactly(3, 3, 3);
	}

	@Test
	void aHoldThatRunsOutCreatesNothingAndAsksForNoMint() throws Exception {
		checkout(alice, "key-1");
		jdbc.update("UPDATE purchase_order SET expires_at = created_at WHERE brand_id = ?", brandId);
		holds.releaseExpired(Instant.now().plus(1, ChronoUnit.DAYS));

		assertThat(jdbc.queryForObject("SELECT status FROM purchase_order WHERE brand_id = ?", String.class, brandId))
				.isEqualTo("EXPIRED");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM adc WHERE brand_id = ?", Integer.class, brandId)).isZero();
		assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM outbox_event WHERE event_type LIKE '%mint%'
					AND aggregate_id IN (SELECT pack_id FROM pack WHERE brand_id = ?)
				""", Integer.class, brandId)).isZero();
	}

	private void checkout(Collector collector, String key) throws Exception {
		as(collector, post(ORDERS).header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
				.content("{\"packDefinitionId\":\"" + definition + "\"}")).andExpect(status().isCreated());
	}

	private String body(Collector collector,
			org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, int expected)
			throws Exception {
		return as(collector, request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
	}

	private String login(String email, String password) throws Exception {
		String response = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "password": "%s"}
						""".formatted(email, password)))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		return response.split("\"accessToken\":\"")[1].split("\"")[0];
	}

	private void deliver() {
		for (List<RawProviderEvent> batch = provider.drainEvents(); !batch.isEmpty(); batch = provider.drainEvents()) {
			batch.forEach(purchases::onProviderEvent);
		}
	}

	private ResultActions as(Collector collector,
			org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) throws Exception {
		return mockMvc.perform(request.header("Authorization", "Bearer " + collector.token()));
	}

	private Collector registerCollector() throws Exception {
		String email = "buy-" + UUID.randomUUID() + "@example.com";
		String response = mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Buyer", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		UUID collectorId = jdbc.queryForObject(
				"SELECT c.collector_id FROM collector c JOIN platform_user u ON u.user_id = c.user_id WHERE u.email = ?",
				UUID.class, email);
		jdbc.update("UPDATE collector SET birth_date = DATE '1990-01-01', age_confirmed_at = now(), country = 'US', region = 'NY' WHERE collector_id = ?", collectorId);
		return new Collector(response.split("\"accessToken\":\"")[1].split("\"")[0], collectorId);
	}
}
