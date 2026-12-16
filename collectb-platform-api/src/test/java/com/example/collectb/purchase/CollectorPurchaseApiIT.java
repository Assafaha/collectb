package com.example.collectb.purchase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.commerce.mock.MockPaymentProvider;
import com.example.collectb.commerce.service.PaymentScreeningPort;
import com.example.collectb.commerce.service.PurchaseService;
import com.example.collectb.commerce.service.RawProviderEvent;
import com.example.collectb.pack.PackFixtures;
import com.example.collectb.pack.PackFixtures.Slot;
import com.example.collectb.pack.PackRecordForger;

/** PK-50: a collector buys over HTTP, sees only their own orders and packs, and cannot buy when not eligible. */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.commerce.purchase.recovery-enabled=false", "collectb.commerce.reconciliation.enabled=false", "collectb.pack-mint.enabled=false" })
@AutoConfigureMockMvc
@Import({ PostgresTestcontainerConfiguration.class, CollectorPurchaseApiIT.Screening.class })
class CollectorPurchaseApiIT {

	private static final String ORDERS = "/api/v1/collectors/me/orders";
	private static final String PACKS = "/api/v1/collectors/me/packs";
	private static final String LIMIT_REACHED = "You have reached the purchase limit for this pack";
	/** Stands in for the provider's fraud screening, which no adapter supplies yet. */
	private static final AtomicBoolean SCREEN_REFUSES = new AtomicBoolean();
	private static final AtomicBoolean SCREEN_BREAKS = new AtomicBoolean();

	@TestConfiguration
	static class Screening {
		@Bean
		PaymentScreeningPort screening() {
			return (orderId, buyerCollectorId, attemptId) -> {
				if (SCREEN_BREAKS.get()) {
					throw new IllegalStateException("screening is down");
				}
				return !SCREEN_REFUSES.get();
			};
		}
	}

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private EditionAllocationService editions;
	@Autowired
	private PurchaseService purchases;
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
		SCREEN_REFUSES.set(false);
		SCREEN_BREAKS.set(false);
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		UUID collectionId = fixtures.collection(brandId, "PUBLISHED");
		jdbc.update("""
				INSERT INTO brand_commercial_terms (terms_id, brand_id, effective_from, hold_minutes, platform_fee_bps,
					payout_schedule, payout_currency, minimum_payout_minor, reserve_days, created_by_user_id, created_at)
				VALUES (?, ?, now() - interval '1 day', 25, 750, 'MONTHLY', 'USD', 1000, 14, ?, now())
				""", UUID.randomUUID(), brandId, fixtures.user());
		templates = IntStream.range(0, 3).mapToObj(i -> fixtures.template(collectionId, "PUBLISHED", 9)).toList();
		definition = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null,
				new Slot(2, templates.get(0), templates.get(1)), new Slot(1, templates.get(2)));
		alice = registerCollector();
		bob = registerCollector();
	}

	@AfterEach
	void cleanUp() {
		jdbc.update("DELETE FROM purchase_block_rule");
		jdbc.update("DELETE FROM checkout_refusal WHERE collector_id IN (?, ?)", alice.collectorId(), bob.collectorId());
		String packs = "(SELECT pack_id FROM pack WHERE brand_id = '" + brandId + "')";
		String adcs = "(SELECT adc_id FROM adc WHERE brand_id = '" + brandId + "')";
		String sales = "(SELECT transaction_id FROM transaction WHERE brand_id = '" + brandId + "')";
		jdbc.update("DELETE FROM outbox_event WHERE aggregate_id IN " + packs);
		PackRecordForger.run(jdbc, "DELETE FROM pack_adc WHERE pack_id IN " + packs);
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
	void aCollectorBuysAPackAndFollowsTheOrder() throws Exception {
		String body = checkout(alice, "key-1", definition).andExpect(status().isCreated())
				.andExpect(jsonPath("$.status").value("HELD"))
				.andExpect(jsonPath("$.priceMinor").value(499))
				.andExpect(jsonPath("$.currency").value("USD"))
				.andExpect(jsonPath("$.expiresAt").exists())
				.andExpect(jsonPath("$.packId").doesNotExist())
				.andReturn().getResponse().getContentAsString();
		UUID orderId = orderId(body);
		checkout(alice, "key-1", definition).andExpect(status().isOk())
				.andExpect(jsonPath("$.orderId").value(orderId.toString()));
		checkout(alice, "key-1", UUID.randomUUID()).andExpect(status().isConflict());

		as(alice, post(ORDERS + "/" + orderId + "/pay")).andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("PAYMENT_PENDING"));
		deliver();
		String paid = as(alice, get(ORDERS + "/" + orderId)).andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("FULFILLED"))
				.andExpect(jsonPath("$.packId").exists())
				.andReturn().getResponse().getContentAsString();
		as(alice, post(ORDERS + "/" + orderId + "/pay")).andExpect(status().isOk());
		as(alice, post(ORDERS + "/" + orderId + "/cancel")).andExpect(status().isConflict());

		assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_attempt WHERE transaction_id IN "
				+ "(SELECT transaction_id FROM purchase_order WHERE order_id = ?)", Integer.class, orderId)).isOne();
		for (String response : new String[] { body, paid }) {
			assertThat(response).doesNotContain("template", "serial", "Fee", "Terms", "buyer", "Blocked");
		}
		as(alice, get(PACKS)).andExpect(jsonPath("$.totalItems").value(1));
		as(bob, get(PACKS)).andExpect(jsonPath("$.totalItems").value(0));
	}

	@Test
	void anotherCollectorsOrderLooksLikeNoOrder() throws Exception {
		UUID orderId = orderId(checkout(alice, "key-1", definition).andReturn().getResponse().getContentAsString());

		for (UUID id : new UUID[] { orderId, UUID.randomUUID() }) {
			for (var request : List.of(get(ORDERS + "/" + id), post(ORDERS + "/" + id + "/pay"),
					post(ORDERS + "/" + id + "/cancel"))) {
				String body = as(bob, request).andExpect(status().isNotFound()).andReturn().getResponse()
						.getContentAsString();
				assertThat(body).isEqualTo("Not found");
			}
		}
		as(alice, get(ORDERS + "/" + orderId)).andExpect(jsonPath("$.status").value("HELD"));
		as(alice, post(ORDERS + "/" + orderId + "/cancel")).andExpect(jsonPath("$.status").value("CANCELLED"));
		as(alice, post(ORDERS + "/" + orderId + "/pay")).andExpect(status().isConflict());
	}

	@Test
	void theBuyerIsTheTokensCollectorWhateverTheBodySays() throws Exception {
		as(alice, post(ORDERS).header("Idempotency-Key", "key-1").contentType(MediaType.APPLICATION_JSON)
				.content("{\"packDefinitionId\":\"" + definition + "\",\"buyerCollectorId\":\"" + bob.collectorId()
						+ "\"}"))
				.andExpect(status().isCreated());

		assertThat(jdbc.queryForList("SELECT buyer_collector_id FROM purchase_order WHERE brand_id = ?", UUID.class,
				brandId)).containsExactly(alice.collectorId());
	}

	@Test
	void aMissingOrBlankKeyIsRejected() throws Exception {
		String body = "{\"packDefinitionId\":\"" + definition + "\"}";
		as(alice, post(ORDERS).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isBadRequest());
		checkout(alice, " ", definition).andExpect(status().isBadRequest());
		checkout(alice, "k".repeat(101), definition).andExpect(status().isBadRequest());

		assertThat(orderCount()).isZero();
	}

	@Test
	void aSuspendedOrClosedCollectorCannotBuy() throws Exception {
		setStatus(alice, "SUSPENDED");
		checkout(alice, "key-1", definition).andExpect(status().isForbidden());
		setStatus(alice, "CLOSED");
		checkout(alice, "key-2", definition).andExpect(status().isForbidden());
		assertThat(orderCount()).isZero();

		// suspended after holding
		UUID orderId = orderId(checkout(bob, "key-1", definition).andReturn().getResponse().getContentAsString());
		setStatus(bob, "SUSPENDED");
		as(bob, post(ORDERS + "/" + orderId + "/pay")).andExpect(status().isConflict());
		as(bob, get(ORDERS + "/" + orderId)).andExpect(jsonPath("$.status").value("HELD"));
	}

	@Test
	void onlyCollectorsUseTheseEndpoints() throws Exception {
		mockMvc.perform(get(ORDERS + "/" + UUID.randomUUID())).andExpect(status().isUnauthorized());
		mockMvc.perform(get(PACKS + "/opened")).andExpect(status().isUnauthorized());
		String response = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "admin@example.com", "password": "abc123"}
						""")).andReturn().getResponse().getContentAsString();
		Collector admin = new Collector(response.split("\"accessToken\":\"")[1].split("\"")[0], null);

		checkout(admin, "key-1", definition).andExpect(status().isForbidden());
	}

	@Test
	void anUnsellablePackSaysNoMoreThanThat() throws Exception {
		assertThat(checkout(alice, "key-1", UUID.randomUUID()).andExpect(status().isConflict()).andReturn()
				.getResponse().getContentAsString()).isEqualTo("This pack is not on sale");
	}

	@Test
	void anAccountCannotHammerCheckout() throws Exception {
		for (int i = 0; i < 20; i++) {
			checkout(alice, "key-" + i, UUID.randomUUID()).andExpect(status().isConflict());
		}
		checkout(alice, "key-over", definition).andExpect(status().isTooManyRequests())
				.andExpect(header().string("Retry-After", "60"));
		// the limit is per account
		checkout(bob, "key-1", definition).andExpect(status().isCreated());
	}

	@Test
	void theOpenedListShowsOnlyOnesOwnOpenedPacks() throws Exception {
		UUID orderId = orderId(checkout(alice, "key-1", definition).andReturn().getResponse().getContentAsString());
		as(alice, post(ORDERS + "/" + orderId + "/pay"));
		deliver();
		as(alice, get(PACKS + "/opened")).andExpect(jsonPath("$.totalItems").value(0));
		// what PK-34's confirmed mint will do
		jdbc.update("UPDATE adc SET mint_status = 'CONFIRMED', issuance_status = 'ISSUED', issued_at = now() "
				+ "WHERE brand_id = ?", brandId);
		UUID packId = jdbc.queryForObject("SELECT pack_id FROM purchase_order WHERE order_id = ?", UUID.class,
				orderId);
		as(alice, post(PACKS + "/" + packId + "/open")).andExpect(status().isOk());

		as(alice, get(PACKS + "/opened")).andExpect(jsonPath("$.totalItems").value(1))
				.andExpect(jsonPath("$.items[0].packId").value(packId.toString()))
				.andExpect(jsonPath("$.items[0].cardCount").value(3));
		as(bob, get(PACKS + "/opened")).andExpect(jsonPath("$.totalItems").value(0));
		as(alice, get(PACKS)).andExpect(jsonPath("$.totalItems").value(0));
		as(alice, get(PACKS + "/opened?size=0")).andExpect(status().isBadRequest());
	}

	@Test
	void aCollectorBuysNoMoreThanThePacksLimit() throws Exception {
		limit(1);
		UUID first = orderId(checkout(alice, "key-1", definition).andExpect(status().isCreated()).andReturn()
				.getResponse().getContentAsString());
		assertThat(checkout(alice, "key-2", definition).andExpect(status().isConflict()).andReturn().getResponse()
				.getContentAsString()).isEqualTo(LIMIT_REACHED);
		// a repeat of the first request is not a second purchase
		checkout(alice, "key-1", definition).andExpect(status().isOk());
		// the limit is per collector
		checkout(bob, "key-1", definition).andExpect(status().isCreated());

		// a released order gives the allowance back
		as(alice, post(ORDERS + "/" + first + "/cancel")).andExpect(status().isOk());
		UUID second = orderId(checkout(alice, "key-3", definition).andExpect(status().isCreated()).andReturn()
				.getResponse().getContentAsString());

		// a bought pack counts for good
		as(alice, post(ORDERS + "/" + second + "/pay"));
		deliver();
		as(alice, get(ORDERS + "/" + second)).andExpect(jsonPath("$.status").value("FULFILLED"));
		checkout(alice, "key-4", definition).andExpect(status().isConflict());
	}

	@Test
	void aPackWithoutItsOwnLimitHasThePlatforms() throws Exception {
		for (int i = 0; i < 10; i++) {
			UUID order = orderId(checkout(alice, "key-" + i, definition).andExpect(status().isCreated()).andReturn()
					.getResponse().getContentAsString());
			// as if bought, without using up the stock
			as(alice, post(ORDERS + "/" + order + "/cancel")).andExpect(status().isOk());
			jdbc.update("UPDATE purchase_order SET status = 'REFUND_PENDING' WHERE order_id = ?", order);
		}

		assertThat(checkout(alice, "key-over", definition).andExpect(status().isConflict()).andReturn()
				.getResponse().getContentAsString()).isEqualTo(LIMIT_REACHED);
	}

	@Test
	void theLimitHoldsWhenCheckoutsArriveTogether() throws Exception {
		limit(1);
		int requests = 3;
		CountDownLatch start = new CountDownLatch(1);
		try (ExecutorService pool = Executors.newFixedThreadPool(requests)) {
			List<Future<Integer>> results = IntStream.range(0, requests).mapToObj(i -> pool.submit(() -> {
				start.await();
				return checkout(alice, "together-" + i, definition).andReturn().getResponse().getStatus();
			})).toList();
			start.countDown();

			List<Integer> statuses = new ArrayList<>();
			for (Future<Integer> result : results) {
				statuses.add(result.get(60, TimeUnit.SECONDS));
			}
			assertThat(statuses).containsExactlyInAnyOrder(201, 409, 409);
		}
		assertThat(orderCount()).isOne();
	}

	@Test
	void aPaymentThatScreeningRefusesTakesNoMoney() throws Exception {
		UUID orderId = orderId(checkout(alice, "key-1", definition).andReturn().getResponse().getContentAsString());
		SCREEN_REFUSES.set(true);

		as(alice, post(ORDERS + "/" + orderId + "/pay"));
		deliver();

		as(alice, get(ORDERS + "/" + orderId)).andExpect(jsonPath("$.status").value("FAILED"))
				.andExpect(jsonPath("$.packId").doesNotExist());
		assertThat(jdbc.queryForObject("SELECT count(*) FROM settlement_record WHERE transaction_id IN "
				+ "(SELECT transaction_id FROM purchase_order WHERE order_id = ?)", Integer.class, orderId)).isZero();
	}

	@Test
	void aScreeningThatCannotAnswerIsNoPass() throws Exception {
		UUID orderId = orderId(checkout(alice, "key-1", definition).andReturn().getResponse().getContentAsString());
		SCREEN_BREAKS.set(true);

		as(alice, post(ORDERS + "/" + orderId + "/pay"));
		deliver();

		as(alice, get(ORDERS + "/" + orderId)).andExpect(jsonPath("$.status").value("FAILED"));
	}

	// PK-63: age and place

	@Test
	void aBuyerWhoHasNotConfirmedTheirAgeOrPlaceCannotStartCheckout() throws Exception {
		jdbc.update("UPDATE collector SET birth_date = NULL, age_confirmed_at = NULL WHERE collector_id = ?",
				alice.collectorId());
		assertThat(checkout(alice, "key-1", definition).andExpect(status().isForbidden()).andReturn().getResponse()
				.getContentAsString()).isEqualTo("Confirm your birth date in your profile to buy packs");

		jdbc.update("UPDATE collector SET country = NULL, region = NULL WHERE collector_id = ?", bob.collectorId());
		assertThat(checkout(bob, "key-1", definition).andExpect(status().isForbidden()).andReturn().getResponse()
				.getContentAsString()).isEqualTo("Add your country in your profile to buy packs");

		assertThat(orderCount()).isZero();
		assertThat(refusals(alice)).containsExactly("AGE_UNCONFIRMED");
		assertThat(refusals(bob)).containsExactly("LOCATION_UNKNOWN");
	}

	@Test
	void aMinorCannotStartCheckoutAndTheRefusalIsRecorded() throws Exception {
		jdbc.update("UPDATE collector SET birth_date = current_date - interval '17 years' WHERE collector_id = ?",
				alice.collectorId());
		assertThat(checkout(alice, "key-1", definition).andExpect(status().isForbidden()).andReturn().getResponse()
				.getContentAsString()).isEqualTo("Packs are sold only to adults");
		// the day they turn 18
		jdbc.update("UPDATE collector SET birth_date = current_date - interval '18 years' WHERE collector_id = ?",
				alice.collectorId());
		checkout(alice, "key-2", definition).andExpect(status().isCreated());

		assertThat(refusals(alice)).containsExactly("UNDERAGE");
		assertThat(jdbc.queryForObject("SELECT country || region FROM checkout_refusal WHERE collector_id = ?",
				String.class, alice.collectorId())).isEqualTo("USNY");
	}

	@Test
	void aBlockedStateOrCountryCannotStartCheckoutAndNoHoldIsMade() throws Exception {
		String admin = adminToken();
		String nyRule = block(admin, "US", "NY").andExpect(status().isCreated())
				.andExpect(jsonPath("$.region").value("NY")).andReturn().getResponse().getContentAsString();
		jdbc.update("UPDATE collector SET region = 'TX' WHERE collector_id = ?", bob.collectorId());

		assertThat(checkout(alice, "key-1", definition).andExpect(status().isForbidden()).andReturn().getResponse()
				.getContentAsString()).isEqualTo("Packs are not available where you are");
		assertThat(orderCount()).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM pack WHERE brand_id = ?", Integer.class, brandId))
				.isZero();
		checkout(bob, "key-1", definition).andExpect(status().isCreated());

		// a whole country
		jdbc.update("UPDATE collector SET country = 'CA', region = NULL WHERE collector_id = ?", bob.collectorId());
		block(admin, "CA", null).andExpect(status().isCreated());
		checkout(bob, "key-2", definition).andExpect(status().isForbidden());
		assertThat(refusals(alice)).containsExactly("LOCATION_BLOCKED");

		// lifting the state block lets the buyer in, and the rule stays on record
		UUID ruleId = UUID.fromString(nyRule.split("\"ruleId\":\"")[1].split("\"")[0]);
		mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
				.delete("/api/v1/admin/purchase-restrictions/blocked/" + ruleId)
				.header("Authorization", "Bearer " + admin)).andExpect(status().isNoContent());
		checkout(alice, "key-2", definition).andExpect(status().isCreated());
		assertThat(jdbc.queryForObject("SELECT count(*) FROM purchase_block_rule WHERE rule_id = ? AND removed_at "
				+ "IS NOT NULL AND removed_by_user_id IS NOT NULL", Integer.class, ruleId)).isOne();
		// it is gone for good, and the same place can be blocked again
		mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
				.delete("/api/v1/admin/purchase-restrictions/blocked/" + ruleId)
				.header("Authorization", "Bearer " + admin)).andExpect(status().isNotFound());
		block(admin, "US", "NY").andExpect(status().isCreated());
		// a state rule does not block the same code in another country, or the whole US
		jdbc.update("UPDATE collector SET country = 'MX', region = NULL WHERE collector_id = ?", alice.collectorId());
		block(admin, "US", "ON").andExpect(status().isCreated());
		checkout(alice, "key-3", definition).andExpect(status().isCreated());
		jdbc.update("UPDATE collector SET country = 'US', region = 'TX' WHERE collector_id = ?", alice.collectorId());
		checkout(alice, "key-4", definition).andExpect(status().isCreated());
	}

	@Test
	void aPlaceBlockedAfterTheHoldStopsThePayment() throws Exception {
		UUID orderId = orderId(checkout(alice, "key-1", definition).andExpect(status().isCreated()).andReturn()
				.getResponse().getContentAsString());
		block(adminToken(), "US", "NY").andExpect(status().isCreated());

		as(alice, post(ORDERS + "/" + orderId + "/pay")).andExpect(status().isConflict());
		as(alice, get(ORDERS + "/" + orderId)).andExpect(jsonPath("$.status").value("HELD"));
		assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_attempt WHERE transaction_id IN "
				+ "(SELECT transaction_id FROM purchase_order WHERE order_id = ?)", Integer.class, orderId)).isZero();
	}

	@Test
	void onlyAPlatformAdminReadsOrEditsTheBlockList() throws Exception {
		String brandAdmin = login("Satoshi@example.com");
		String admin = adminToken();
		for (String token : new String[] { alice.token(), brandAdmin }) {
			mockMvc.perform(get("/api/v1/admin/purchase-restrictions").header("Authorization", "Bearer " + token))
					.andExpect(status().isForbidden());
			block(token, "US", "NY").andExpect(status().isForbidden());
			mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
					.delete("/api/v1/admin/purchase-restrictions/blocked/" + UUID.randomUUID())
					.header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
		}
		mockMvc.perform(get("/api/v1/admin/purchase-restrictions")).andExpect(status().is4xxClientError());
		assertThat(jdbc.queryForObject("SELECT count(*) FROM purchase_block_rule", Integer.class)).isZero();

		mockMvc.perform(get("/api/v1/admin/purchase-restrictions").header("Authorization", "Bearer " + admin))
				.andExpect(status().isOk()).andExpect(jsonPath("$.minimumAge").value(18))
				.andExpect(jsonPath("$.blocked").isEmpty());
		// bad input, and blocking twice is one rule
		block(admin, "ZZ", null).andExpect(status().isBadRequest());
		block(admin, "CA", "ON").andExpect(status().isBadRequest());
		block(admin, "US", "N1").andExpect(status().isBadRequest());
		block(admin, "US", "NY").andExpect(status().isCreated());
		block(admin, "us", "ny").andExpect(status().isCreated());
		assertThat(jdbc.queryForObject("SELECT count(*) FROM purchase_block_rule WHERE removed_at IS NULL",
				Integer.class)).isOne();
	}

	private ResultActions block(String token, String country, String region) throws Exception {
		return mockMvc.perform(post("/api/v1/admin/purchase-restrictions/blocked")
				.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
				.content("{\"country\":\"" + country + "\",\"region\":" + (region == null ? "null" : "\"" + region + "\"")
						+ "}"));
	}

	private String adminToken() throws Exception {
		return login("admin@example.com");
	}

	private String login(String email) throws Exception {
		String response = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"" + email + "\", \"password\": \"abc123\"}")).andReturn()
				.getResponse().getContentAsString();
		return response.split("\"accessToken\":\"")[1].split("\"")[0];
	}

	private List<String> refusals(Collector collector) {
		return jdbc.queryForList("SELECT reason FROM checkout_refusal WHERE collector_id = ? ORDER BY created_at",
				String.class, collector.collectorId());
	}

	private void limit(int max) {
		jdbc.update("UPDATE pack_definition SET max_per_collector = ? WHERE pack_definition_id = ?", max, definition);
	}

	private void deliver() {
		for (List<RawProviderEvent> batch = provider.drainEvents(); !batch.isEmpty(); batch = provider.drainEvents()) {
			batch.forEach(purchases::onProviderEvent);
		}
	}

	private void setStatus(Collector collector, String status) {
		jdbc.update("UPDATE collector SET account_status = ? WHERE collector_id = ?", status, collector.collectorId());
	}

	private int orderCount() {
		return jdbc.queryForObject("SELECT count(*) FROM purchase_order WHERE brand_id = ?", Integer.class, brandId);
	}

	private static UUID orderId(String body) {
		return UUID.fromString(body.split("\"orderId\":\"")[1].split("\"")[0]);
	}

	private ResultActions checkout(Collector collector, String key, UUID pack) throws Exception {
		return as(collector, post(ORDERS).header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
				.content("{\"packDefinitionId\":\"" + pack + "\"}"));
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
