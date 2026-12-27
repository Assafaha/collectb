package com.example.collectb.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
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
import org.springframework.transaction.support.TransactionTemplate;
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

/** PK-41: what a delivered sale owes its brand, what a refund takes back, and who may see or pay it. */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.commerce.purchase.recovery-enabled=false", "collectb.commerce.reconciliation.enabled=false", "collectb.pack-mint.enabled=false" })
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class PayoutLedgerIT {

	// price 499, fee 750 bps rounded down to 37, so the brand's net is 462; 40% of it held back, rounded up
	private static final long NET = 462;
	private static final long RESERVE = 185;
	private static final long PAYABLE = NET - RESERVE;

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private TransactionTemplate tx;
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

	private PackFixtures fixtures;
	private UUID brandId;
	private UUID definition;
	private List<UUID> templates;
	private UUID buyer;
	private String admin;

	@BeforeEach
	void setUp() throws Exception {
		provider.reset();
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		UUID collectionId = fixtures.collection(brandId, "PUBLISHED");
		terms(0, 1);
		templates = IntStream.range(0, 3).mapToObj(i -> fixtures.template(collectionId, "PUBLISHED", 9)).toList();
		definition = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null,
				new Slot(2, templates.get(0), templates.get(1)), new Slot(1, templates.get(2)));
		buyer = UUID.randomUUID();
		jdbc.update("INSERT INTO collector (collector_id, user_id, display_name, birth_date, age_confirmed_at, country, region) VALUES (?, ?, 'Buyer', DATE '1990-01-01', now(), 'US', 'NY')", buyer,
				fixtures.user());
		admin = login("padmin@example.com", "abc123");
	}

	@AfterEach
	void cleanUp() {
		String packs = "(SELECT pack_id FROM pack WHERE brand_id = '" + brandId + "')";
		String adcs = "(SELECT adc_id FROM adc WHERE brand_id = '" + brandId + "')";
		String sales = "(SELECT transaction_id FROM transaction WHERE brand_id = '" + brandId + "')";
		jdbc.update("DELETE FROM outbox_event WHERE aggregate_id IN " + packs);
		PackRecordForger.run(jdbc, "DELETE FROM pack_refund WHERE pack_id IN " + packs,
				"DELETE FROM pack_void WHERE pack_id IN " + packs);
		PackRecordForger.run(jdbc, "DELETE FROM pack_adc WHERE pack_id IN " + packs);
		jdbc.update("DELETE FROM ownership_record WHERE adc_id IN " + adcs);
		templates.forEach(t -> jdbc.update("DELETE FROM edition_serial WHERE template_id = ?", t));
		jdbc.update("DELETE FROM adc WHERE brand_id = ?", brandId);
		PackRecordForger.run(jdbc, "DELETE FROM system_refund WHERE order_id IN "
				+ "(SELECT order_id FROM purchase_order WHERE brand_id = '" + brandId + "')");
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
		jdbc.update("DELETE FROM collector WHERE collector_id = ?", buyer);
	}

	@Test
	void aDeliveredSaleAccruesItsNetExactly() throws Exception {
		HoldOrder order = buy();
		purchases.recover();

		assertThat(jdbc.queryForMap("""
				SELECT s.gross_amount_minor AS gross, s.fee_amount_minor + s.net_amount_minor AS parts
				FROM settlement_record s JOIN purchase_order o ON o.transaction_id = s.transaction_id
				WHERE o.order_id = ?
				""", order.orderId())).containsEntry("gross", 499L).containsEntry("parts", 499L);
		assertThat(rows()).containsExactlyInAnyOrder("ACCRUAL PAYABLE " + PAYABLE, "ACCRUAL RESERVE " + RESERVE);
		ledger(admin).andExpect(status().isOk()).andExpect(jsonPath("$.totalEntries").value(2))
				.andExpect(jsonPath("$.totals[0].availableMinor").value(PAYABLE))
				.andExpect(jsonPath("$.totals[0].pendingMinor").value(RESERVE))
				.andExpect(jsonPath("$.entries[0].netMinor").value(NET))
				.andExpect(jsonPath("$.entries[0].orderId").doesNotExist())
				.andExpect(jsonPath("$.entries[0].packId").doesNotExist());
	}

	@Test
	void aRefundReversesTheAccrualOnce() throws Exception {
		HoldOrder order = buy();

		mockMvc.perform(post("/api/v1/admin/packs/" + order.packId() + "/refund")
				.header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
				.content("{\"reason\":\"test\"}")).andExpect(status().isOk());
		List<RawProviderEvent> reports = provider.drainEvents();
		reports.forEach(purchases::onProviderEvent);
		reports.forEach(purchases::onProviderEvent);

		assertThat(rows()).containsExactlyInAnyOrder("ACCRUAL PAYABLE " + PAYABLE, "ACCRUAL RESERVE " + RESERVE,
				"REVERSAL PAYABLE -" + PAYABLE, "REVERSAL RESERVE -" + RESERVE);
		ledger(admin).andExpect(jsonPath("$.totals[0].availableMinor").value(0))
				.andExpect(jsonPath("$.totals[0].pendingMinor").value(0));
		pay(admin, "after-refund").andExpect(status().isConflict());
	}

	@Test
	void whatIsDueIsPaidOnce() throws Exception {
		buy();

		String first = pay(admin, "first").andExpect(status().isOk()).andExpect(jsonPath("$.amountMinor").value(PAYABLE))
				.andExpect(jsonPath("$.entries").value(1)).andReturn().getResponse().getContentAsString();
		String again = pay(admin, "first").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		assertThat(again).isEqualTo(first);
		pay(admin, "second").andExpect(status().isConflict());

		ledger(admin).andExpect(jsonPath("$.totals[0].paidMinor").value(PAYABLE))
				.andExpect(jsonPath("$.totals[0].availableMinor").value(0));
	}

	@Test
	void aRefundAfterThePayoutIsTakenFromLaterSales() throws Exception {
		HoldOrder order = buy();
		pay(admin, "first").andExpect(status().isOk());
		providerRefunds(order, 499);

		ledger(admin).andExpect(jsonPath("$.totals[0].availableMinor").value(-PAYABLE));
		buy();
		// the new sale only makes good what was already paid out
		pay(admin, "second").andExpect(status().isConflict());
		buy();
		pay(admin, "third").andExpect(status().isOk()).andExpect(jsonPath("$.amountMinor").value(PAYABLE));
	}

	@Test
	void aBalanceUnderTheMinimumWaits() throws Exception {
		terms(1000, 2);
		buy();

		pay(admin, "small").andExpect(status().isConflict());

		assertThat(jdbc.queryForObject("SELECT count(*) FROM brand_payout_batch WHERE brand_id = ?", Integer.class,
				brandId)).isZero();
	}

	@Test
	void aSaleTheProviderDisputesIsHeld() throws Exception {
		HoldOrder order = buy();
		providerRefunds(order, 1);

		ledger(admin).andExpect(jsonPath("$.totals[0].heldMinor").value(PAYABLE));
		pay(admin, "held").andExpect(status().isConflict());
	}

	@Test
	void aSaleInAnotherCurrencyThanThePayoutCurrencyCanStillBePaid() throws Exception {
		buy();
		// the contract moves to euros after a sale in dollars
		terms(1000, 2, "EUR");

		pay(admin, "euros").andExpect(status().isConflict());
		mockMvc.perform(post("/api/v1/admin/brands/" + brandId + "/payouts?currency=USD")
				.header("Authorization", "Bearer " + admin).header("Idempotency-Key", "dollars"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.amountMinor").value(PAYABLE));
	}

	@Test
	void aSaleSomeoneElseIsChangingIsLeftForTheNextRun() throws Exception {
		HoldOrder order = buy();

		tx.executeWithoutResult(held -> {
			jdbc.queryForList("SELECT 1 FROM purchase_order WHERE order_id = ? FOR UPDATE", order.orderId());
			CompletableFuture<Integer> run = CompletableFuture.supplyAsync(() -> {
				try {
					return pay(admin, "locked").andReturn().getResponse().getStatus();
				}
				catch (Exception ex) {
					throw new IllegalStateException(ex);
				}
			});
			assertThat(run.orTimeout(30, TimeUnit.SECONDS).join()).isEqualTo(409);
		});
		pay(admin, "released").andExpect(status().isOk());
	}

	@Test
	void concurrentRunsPayEachEntryOnce() throws Exception {
		buy();
		ExecutorService pool = Executors.newFixedThreadPool(4);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Integer>> running = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			String key = "run-" + i;
			running.add(pool.submit(() -> {
				start.await();
				return pay(admin, key).andReturn().getResponse().getStatus();
			}));
		}
		start.countDown();
		List<Integer> results = new ArrayList<>();
		for (Future<Integer> result : running) {
			results.add(result.get(60, TimeUnit.SECONDS));
		}
		pool.shutdown();

		assertThat(results).containsExactlyInAnyOrder(200, 409, 409, 409);
	}

	@Test
	void onlyTheBrandsAdminsSeeTheLedgerAndOnlyPlatformAdminsPay() throws Exception {
		buy();
		String own = userWith("BRAND_ADMIN", "BRAND", brandId);
		UUID otherBrand = fixtures.brand();
		String other = userWith("BRAND_ADMIN", "BRAND", otherBrand);

		ledger(own).andExpect(status().isOk()).andExpect(jsonPath("$.totalEntries").value(2));
		ledger(other).andExpect(status().isForbidden());
		for (String role : new String[] { "BRAND_EDITOR", "BRAND_VIEWER" }) {
			ledger(userWith(role, "BRAND", brandId)).andExpect(status().isForbidden());
		}
		ledger(userWith("COLLECTOR", "COLLECTOR", null)).andExpect(status().isForbidden());
		mockMvc.perform(get("/api/v1/brands/" + brandId + "/payout-ledger"))
				.andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(401, 403, 302));
		pay(own, "mine").andExpect(status().isForbidden());
		pay(other, "theirs").andExpect(status().isForbidden());
	}

	private void terms(long minimumPayout, int version) {
		terms(minimumPayout, version, "USD");
	}

	private void terms(long minimumPayout, int version, String currency) {
		jdbc.update("""
				INSERT INTO brand_commercial_terms (terms_id, brand_id, effective_from, hold_minutes, platform_fee_bps,
					payout_schedule, payout_currency, minimum_payout_minor, reserve_days, reserve_bps,
					created_by_user_id, created_at)
				VALUES (?, ?, now() - interval '1 day' + ? * interval '1 minute', 25, 750, 'MONTHLY', ?, ?, 14, 4000,
					?, now())
				""", UUID.randomUUID(), brandId, version, currency, minimumPayout, fixtures.user());
	}

	private HoldOrder buy() {
		HoldOrder order = holds.hold(buyer, definition, UUID.randomUUID().toString()).order();
		purchases.pay(order.orderId(), buyer);
		pump();
		return order;
	}

	private void pump() {
		for (List<RawProviderEvent> batch = provider.drainEvents(); !batch.isEmpty(); batch = provider.drainEvents()) {
			batch.forEach(purchases::onProviderEvent);
		}
	}

	/** The provider reports, unasked, that it refunded this much. */
	private void providerRefunds(HoldOrder order, long amount) {
		UUID attemptId = jdbc.queryForObject("""
				SELECT a.attempt_id FROM payment_attempt a JOIN purchase_order o ON o.transaction_id = a.transaction_id
				WHERE o.order_id = ?
				""", UUID.class, order.orderId());
		purchases.onProviderEvent(provider.forge("refund-" + order.orderId(), attemptId, PaymentEventType.REFUNDED,
				amount, "USD"));
	}

	private List<String> rows() {
		return jdbc.queryForList("""
				SELECT entry_type || ' ' || portion || ' ' || amount_minor FROM brand_payout_accrual WHERE brand_id = ?
				""", String.class, brandId);
	}

	private ResultActions ledger(String token) throws Exception {
		return mockMvc.perform(get("/api/v1/brands/" + brandId + "/payout-ledger")
				.header("Authorization", "Bearer " + token));
	}

	private ResultActions pay(String token, String key) throws Exception {
		return mockMvc.perform(post("/api/v1/admin/brands/" + brandId + "/payouts")
				.header("Authorization", "Bearer " + token).header("Idempotency-Key", key));
	}

	private String login(String email, String password) throws Exception {
		String response = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "password": "%s"}
						""".formatted(email, password)))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		return response.split("\"accessToken\":\"")[1].split("\"")[0];
	}

	/** A fresh user holding only the given role. */
	private String userWith(String role, String scopeType, UUID scopeId) throws Exception {
		String email = "payout-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Payout", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated());
		jdbc.update("""
				UPDATE role_assignment SET role_id = (SELECT role_id FROM role WHERE role_name = ?),
						scope_type = ?, scope_id = ?
				WHERE user_id = (SELECT user_id FROM platform_user WHERE email = ?)
				""", role, scopeType, scopeId, email);
		String response = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return response.split("\"accessToken\":\"")[1].split("\"")[0];
	}
}
