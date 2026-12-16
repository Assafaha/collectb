package com.example.collectb.vault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.commerce.mock.MockPaymentProvider;
import com.example.collectb.commerce.model.PaymentEventType;
import com.example.collectb.commerce.service.CheckoutHoldService;
import com.example.collectb.commerce.service.HoldOrder;
import com.example.collectb.commerce.service.PurchaseService;
import com.example.collectb.commerce.service.RawProviderEvent;
import com.example.collectb.pack.PackFixtures;
import com.example.collectb.pack.PackFixtures.Slot;
import com.example.collectb.pack.PackRecordForger;

/** PK-35: an administrator takes back a sealed pack the buyer still holds, once, and the money goes back once. */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.commerce.purchase.recovery-enabled=false", "collectb.commerce.reconciliation.enabled=false", "collectb.pack-mint.enabled=false" })
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class PackRefundIT {

	private static final String PACKS = "/api/v1/collectors/me/packs";
	private static final String VAULT = "/api/v1/collectors/me/adcs";
	private static final int CARDS = 3;

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private EditionAllocationService editions;
	@Autowired
	private CheckoutHoldService holds;
	@Autowired
	private PurchaseService purchases;
	@Autowired
	private MockPaymentProvider provider;

	private record Collector(String token, UUID collectorId) {
	}

	private PackFixtures fixtures;
	private UUID brandId;
	private List<UUID> templates;
	private Collector alice;
	private Collector bob;
	private String admin;
	private HoldOrder order;

	@BeforeEach
	void buyAPack() throws Exception {
		provider.release();
		provider.drainEvents();
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		UUID collectionId = fixtures.collection(brandId, "PUBLISHED");
		jdbc.update("""
				INSERT INTO brand_commercial_terms (terms_id, brand_id, effective_from, hold_minutes, platform_fee_bps,
					payout_schedule, payout_currency, minimum_payout_minor, reserve_days, created_by_user_id, created_at)
				VALUES (?, ?, now() - interval '1 day', 25, 750, 'MONTHLY', 'USD', 1000, 14, ?, now())
				""", UUID.randomUUID(), brandId, fixtures.user());
		templates = IntStream.range(0, CARDS)
				.mapToObj(i -> fixtures.template(collectionId, "PUBLISHED", 5)).toList();
		UUID definition = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null,
				new Slot(2, templates.get(0), templates.get(1)), new Slot(1, templates.get(2)));
		alice = registerCollector();
		bob = registerCollector();
		admin = token(mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "admin@example.com", "password": "abc123"}
						"""))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
		order = holds.hold(alice.collectorId(), definition, UUID.randomUUID().toString()).order();
		purchases.pay(order.orderId(), alice.collectorId());
		deliver();
		assertThat(packStatus()).isEqualTo("SEALED");
	}

	@AfterEach
	void cleanUp() {
		String packs = "(SELECT pack_id FROM pack WHERE brand_id = '" + brandId + "')";
		String adcs = "(SELECT adc_id FROM adc WHERE brand_id = '" + brandId + "')";
		String sales = "(SELECT transaction_id FROM transaction WHERE brand_id = '" + brandId + "')";
		jdbc.update("DELETE FROM outbox_event WHERE aggregate_id IN " + packs);
		PackRecordForger.run(jdbc, "DELETE FROM pack_refund WHERE pack_id IN " + packs,
				"DELETE FROM pack_void WHERE pack_id IN " + packs,
				"DELETE FROM pack_transfer WHERE pack_id IN " + packs,
				"DELETE FROM pack_adc WHERE pack_id IN " + packs);
		jdbc.update("DELETE FROM ownership_record WHERE adc_id IN " + adcs);
		jdbc.update("DELETE FROM registry_entry WHERE adc_id IN " + adcs);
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
	void aSealedPackIsVoidedAndItsMoneyReturnedOnce() throws Exception {
		refund(admin).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REFUND_PENDING"));

		assertThat(packStatus()).isEqualTo("VOIDED");
		assertThat(cards("issuance_status")).containsOnly("CANCELLED");
		assertThat(serials()).containsOnly("FREE");
		assertThat(openOwnerships()).isZero();
		assertThat(chainStatus()).isEqualTo("NOT_REQUIRED");
		as(alice, get(PACKS)).andExpect(jsonPath("$.totalItems").value(0));
		as(alice, get(VAULT)).andExpect(jsonPath("$.totalItems").value(0));
		assertThat(deliver()).isOne();
		assertThat(orderStatus()).isEqualTo("REFUNDED");
		assertThat(money("payment_attempt", "status")).isEqualTo("REFUNDED");
		assertThat(money("settlement_record", "payment_status")).isEqualTo("REFUNDED");
		assertThat(jdbc.queryForMap("""
				SELECT r.reason, u.email FROM pack_refund r JOIN platform_user u ON u.user_id = r.requested_by_user_id
				WHERE r.pack_id = ?
				""", order.packId())).containsEntry("reason", "test reason").containsEntry("email", "admin@example.com");
		assertThat(jdbc.queryForList("""
				SELECT jsonb_object_keys(payload) FROM outbox_event
				WHERE event_type = 'pack.refund-requested' AND aggregate_id = ?
				""", String.class, order.packId())).containsExactlyInAnyOrder("orderId", "packId", "refundId");
	}

	@Test
	void aRepeatReturnsTheSameRefundAndAsksForNoSecondOne() throws Exception {
		String first = refund(admin).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		assertThat(deliver()).isOne();

		String again = refund(admin).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REFUNDED"))
				.andReturn().getResponse().getContentAsString();

		assertThat(again.split("\"refundId\":\"")[1].split("\"")[0])
				.isEqualTo(first.split("\"refundId\":\"")[1].split("\"")[0]);
		assertThat(deliver()).isZero();
		assertThat(refunds()).isOne();
	}

	@Test
	void aLostRefundReportIsFoundByRecovery() throws Exception {
		refund(admin).andExpect(status().isOk());
		provider.drainEvents();

		purchases.recover();

		assertThat(orderStatus()).isEqualTo("REFUNDED");
	}

	@Test
	void mintedCardsAreBurnedAndTheirSerialsRetired() throws Exception {
		mint("CONFIRMED", "ISSUED");
		jdbc.update("""
				INSERT INTO registry_entry (adc_id, authenticity_hash)
				SELECT adc_id, ? FROM pack_adc WHERE pack_id = ? AND position = 1
				""", "a".repeat(64), order.packId());

		refund(admin).andExpect(status().isOk());

		assertThat(cards("asset_status")).containsOnly("BURNED");
		assertThat(jdbc.queryForList("SELECT registration_status FROM registry_entry WHERE adc_id IN "
				+ "(SELECT adc_id FROM pack_adc WHERE pack_id = ?)", String.class, order.packId()))
				.containsExactly("REVOKED");
		assertThat(serials()).containsOnly("RETIRED");
		assertThat(chainStatus()).isEqualTo("PENDING");
	}

	@Test
	void aFailedMintRetiresTheSerials() throws Exception {
		mint("FAILED", "PENDING_ISSUANCE");

		refund(admin).andExpect(status().isOk());

		assertThat(cards("issuance_status")).containsOnly("CANCELLED");
		assertThat(serials()).containsOnly("RETIRED");
	}

	@Test
	void aPackThatMayNotBeRefundedIsLeftAlone() throws Exception {
		mint("SUBMITTED", "PENDING_ISSUANCE");
		refund(admin).andExpect(status().isConflict());

		mint("CONFIRMED", "ISSUED");
		jdbc.update("""
				UPDATE adc SET asset_status = 'FROZEN'
				WHERE adc_id = (SELECT adc_id FROM pack_adc WHERE pack_id = ? AND position = 2)
				""", order.packId());
		refund(admin).andExpect(status().isConflict());

		assertUntouched();
	}

	@Test
	void anOpenedPackCannotBeRefunded() throws Exception {
		mint("CONFIRMED", "ISSUED");
		open().andExpect(status().isOk());

		refund(admin).andExpect(status().isConflict());

		assertThat(orderStatus()).isEqualTo("FULFILLED");
		assertThat(openOwnerships()).isEqualTo(CARDS);
		assertThat(refunds()).isZero();
	}

	@Test
	void aTransferredPackCannotBeRefundedEvenAfterItCameBack() throws Exception {
		transfer(alice, bob).andExpect(status().isOk());
		refund(admin).andExpect(status().isConflict());

		transfer(bob, alice).andExpect(status().isOk());
		refund(admin).andExpect(status().isConflict());

		assertThat(packStatus()).isEqualTo("SEALED");
		assertThat(refunds()).isZero();
	}

	@Test
	void moneyTheProviderAlreadyReturnedNeedsOnlyTheCardsTakenBack() throws Exception {
		UUID attemptId = jdbc.queryForObject("""
				SELECT a.attempt_id FROM payment_attempt a JOIN purchase_order o ON o.transaction_id = a.transaction_id
				WHERE o.order_id = ?
				""", UUID.class, order.orderId());
		purchases.onProviderEvent(provider.forge("refund", attemptId, PaymentEventType.REFUNDED, 499, "USD"));

		refund(admin).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REFUNDED"));

		assertThat(packStatus()).isEqualTo("VOIDED");
		assertThat(deliver()).isZero();
	}

	@Test
	void onlyAPlatformAdministratorRefunds() throws Exception {
		refund(alice.token()).andExpect(status().isForbidden());
		refund(token(mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "Satoshi@example.com", "password": "abc123"}
						"""))
				.andReturn().getResponse().getContentAsString())).andExpect(status().isForbidden());
		mockMvc.perform(post("/api/v1/admin/packs/" + order.packId() + "/refund")
				.contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"x\"}"))
				.andExpect(status().isForbidden());
		mockMvc.perform(post("/api/v1/admin/packs/" + order.packId() + "/refund")
				.header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
				.content("{\"reason\":\" \"}"))
				.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/v1/admin/packs/" + UUID.randomUUID() + "/refund")
				.header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
				.content("{\"reason\":\"x\"}"))
				.andExpect(status().isNotFound());

		assertUntouched();
	}

	@Test
	void twoRefundsAtOnceAreOneRefund() throws Exception {
		List<Integer> results = together(() -> refund(admin), () -> refund(admin));

		assertThat(results).containsOnly(200);
		assertThat(refunds()).isOne();
		deliver();
		assertThat(orderStatus()).isEqualTo("REFUNDED");
	}

	@Test
	void refundingAndOpeningAtOnceDoOnlyOneOfThem() throws Exception {
		mint("CONFIRMED", "ISSUED");

		List<Integer> results = together(() -> refund(admin), () -> open());

		assertThat(results.stream().filter(code -> code == 200)).hasSize(1);
		assertThat(results).allMatch(code -> code == 200 || code == 404 || code == 409);
		assertThat(packStatus()).isIn("VOIDED", "OPENED");
		assertThat(refunds()).isEqualTo("VOIDED".equals(packStatus()) ? 1 : 0);
	}

	@Test
	void refundingAndTransferringAtOnceDoOnlyOneOfThem() throws Exception {
		List<Integer> results = together(() -> refund(admin), () -> transfer(alice, bob));

		assertThat(results.stream().filter(code -> code == 200)).hasSize(1);
		assertThat(results).allMatch(code -> code == 200 || code == 404 || code == 409);
		assertThat(refunds()).isEqualTo("VOIDED".equals(packStatus()) ? 1 : 0);
	}

	private void assertUntouched() {
		assertThat(packStatus()).isEqualTo("SEALED");
		assertThat(orderStatus()).isEqualTo("FULFILLED");
		assertThat(openOwnerships()).isEqualTo(CARDS);
		assertThat(refunds()).isZero();
		assertThat(provider.drainEvents()).isEmpty();
	}

	private interface Call {
		ResultActions perform() throws Exception;
	}

	private List<Integer> together(Call... calls) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(calls.length);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Integer>> running = new ArrayList<>();
		for (Call call : calls) {
			running.add(pool.submit(() -> {
				start.await();
				return call.perform().andReturn().getResponse().getStatus();
			}));
		}
		start.countDown();
		List<Integer> results = new ArrayList<>();
		for (Future<Integer> result : running) {
			results.add(result.get(60, TimeUnit.SECONDS));
		}
		pool.shutdown();
		return results;
	}

	/** Hands every queued provider report to the platform, and says how many there were. */
	private int deliver() {
		int delivered = 0;
		for (List<RawProviderEvent> batch = provider.drainEvents(); !batch.isEmpty(); batch = provider.drainEvents()) {
			delivered += batch.size();
			batch.forEach(purchases::onProviderEvent);
		}
		return delivered;
	}

	/** What PK-34's mint will leave behind. */
	private void mint(String mintStatus, String issuanceStatus) {
		jdbc.update("""
				UPDATE adc SET mint_status = ?, issuance_status = ?,
					issued_at = CASE WHEN ? = 'ISSUED' THEN now() END
				WHERE brand_id = ?
				""", mintStatus, issuanceStatus, issuanceStatus, brandId);
	}

	private ResultActions refund(String token) throws Exception {
		return mockMvc.perform(post("/api/v1/admin/packs/" + order.packId() + "/refund")
				.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
				.content("{\"reason\":\"test reason\"}"));
	}

	private ResultActions open() throws Exception {
		return as(alice, post(PACKS + "/" + order.packId() + "/open"));
	}

	private ResultActions transfer(Collector sender, Collector recipient) throws Exception {
		return as(sender, post(PACKS + "/" + order.packId() + "/transfer")
				.header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"recipientCollectorId\":\"" + recipient.collectorId() + "\"}"));
	}

	private ResultActions as(Collector collector, MockHttpServletRequestBuilder request) throws Exception {
		return mockMvc.perform(request.header("Authorization", "Bearer " + collector.token()));
	}

	private String packStatus() {
		return jdbc.queryForObject("SELECT pack_status FROM pack WHERE pack_id = ?", String.class, order.packId());
	}

	private String orderStatus() {
		return jdbc.queryForObject("SELECT status FROM purchase_order WHERE order_id = ?", String.class,
				order.orderId());
	}

	private String chainStatus() {
		return jdbc.queryForObject("SELECT chain_status FROM pack_void WHERE pack_id = ?", String.class,
				order.packId());
	}

	private String money(String table, String column) {
		return jdbc.queryForObject("SELECT " + column + " FROM " + table + " WHERE transaction_id = "
				+ "(SELECT transaction_id FROM purchase_order WHERE order_id = ?)", String.class, order.orderId());
	}

	private List<String> cards(String column) {
		return jdbc.queryForList("SELECT a." + column + " FROM adc a JOIN pack_adc pa ON pa.adc_id = a.adc_id "
				+ "WHERE pa.pack_id = ?", String.class, order.packId());
	}

	private List<String> serials() {
		return jdbc.queryForList("""
				SELECT s.status FROM pack_slot_item i JOIN edition_serial s
					ON s.template_id = i.template_id AND s.serial = i.serial
				WHERE i.pack_id = ?
				""", String.class, order.packId());
	}

	private int openOwnerships() {
		return jdbc.queryForObject("""
				SELECT count(*) FROM ownership_record o JOIN pack_adc pa ON pa.adc_id = o.adc_id
				WHERE pa.pack_id = ? AND o.valid_to IS NULL
				""", Integer.class, order.packId());
	}

	private int refunds() {
		return jdbc.queryForObject("SELECT count(*) FROM pack_refund WHERE pack_id = ?", Integer.class,
				order.packId());
	}

	private static String token(String response) {
		return response.split("\"accessToken\":\"")[1].split("\"")[0];
	}

	private Collector registerCollector() throws Exception {
		String email = "refund-" + UUID.randomUUID() + "@example.com";
		String response = mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Refunded", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		UUID collectorId = jdbc.queryForObject(
				"SELECT c.collector_id FROM collector c JOIN platform_user u ON u.user_id = c.user_id WHERE u.email = ?",
				UUID.class, email);
		jdbc.update("UPDATE collector SET birth_date = DATE '1990-01-01', age_confirmed_at = now(), country = 'US', region = 'NY' WHERE collector_id = ?", collectorId);
		return new Collector(token(response), collectorId);
	}
}
