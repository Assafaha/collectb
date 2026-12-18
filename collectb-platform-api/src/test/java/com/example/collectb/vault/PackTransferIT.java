package com.example.collectb.vault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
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
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.model.AcquisitionType;
import com.example.collectb.adc.model.OwnershipStatus;
import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.adc.service.OwnershipLedgerService;
import com.example.collectb.adc.service.SealedPackAdcTransferException;
import com.example.collectb.commerce.mock.MockPaymentProvider;
import com.example.collectb.commerce.model.PaymentEventType;
import com.example.collectb.commerce.service.CheckoutHoldService;
import com.example.collectb.commerce.service.HoldOrder;
import com.example.collectb.commerce.service.PurchaseService;
import com.example.collectb.commerce.service.RawProviderEvent;
import com.example.collectb.pack.PackFixtures;
import com.example.collectb.pack.PackFixtures.Slot;
import com.example.collectb.pack.PackRecordForger;

/** PK-33: a sealed pack moves to another collector with all its cards, once, and stays sealed. */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.commerce.purchase.recovery-enabled=false", "collectb.commerce.reconciliation.enabled=false", "collectb.pack-mint.enabled=false", "collectb.pack-transfer.enabled=false" })
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class PackTransferIT {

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
	@Autowired
	private OwnershipLedgerService ledger;

	private record Collector(String token, UUID collectorId) {
	}

	private PackFixtures fixtures;
	private UUID brandId;
	private List<UUID> templates;
	private Collector alice;
	private Collector bob;
	private Collector carol;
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
		carol = registerCollector();
		order = holds.hold(alice.collectorId(), definition, UUID.randomUUID().toString()).order();
		purchases.pay(order.orderId(), alice.collectorId());
		for (List<RawProviderEvent> batch = provider.drainEvents(); !batch.isEmpty(); batch = provider.drainEvents()) {
			batch.forEach(purchases::onProviderEvent);
		}
		assertThat(packStatus()).isEqualTo("SEALED");
	}

	@AfterEach
	void cleanUp() {
		String packs = "(SELECT pack_id FROM pack WHERE brand_id = '" + brandId + "')";
		String adcs = "(SELECT adc_id FROM adc WHERE brand_id = '" + brandId + "')";
		String sales = "(SELECT transaction_id FROM transaction WHERE brand_id = '" + brandId + "')";
		jdbc.update("DELETE FROM outbox_event WHERE aggregate_id IN " + packs);
		PackRecordForger.run(jdbc, "DELETE FROM pack_transfer WHERE pack_id IN " + packs,
				"DELETE FROM pack_adc WHERE pack_id IN " + packs);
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
	void everyCardMovesAndThePackStaysSealedForItsNewHolder() throws Exception {
		confirmMint();
		String body = transfer(alice, bob, "key-1").andExpect(status().isOk())
				.andExpect(jsonPath("$.recipientCollectorId").value(bob.collectorId().toString()))
				.andReturn().getResponse().getContentAsString();

		assertThat(body).doesNotContain("template", "serial", "adcId");
		assertThat(holderCounts(bob)).isEqualTo(CARDS);
		assertThat(holderCounts(alice)).isZero();
		assertThat(packStatus()).isEqualTo("SEALED");
		as(alice, get(PACKS)).andExpect(jsonPath("$.totalItems").value(0));
		String listed = as(bob, get(PACKS)).andExpect(jsonPath("$.totalItems").value(1))
				.andExpect(jsonPath("$.items[0].transferConfirming").value(true))
				.andReturn().getResponse().getContentAsString();
		templates.forEach(t -> assertThat(listed).doesNotContain(t.toString()));
		as(bob, get(VAULT)).andExpect(jsonPath("$.totalItems").value(0));
		assertThat(jdbc.queryForList("""
				SELECT jsonb_object_keys(payload) FROM outbox_event
				WHERE event_type = 'pack.transferred' AND aggregate_id = ?
				""", String.class, order.packId())).containsExactlyInAnyOrder("packId", "transferId");
	}

	@Test
	void theNewHolderOpensItAndARepeatStillAnswers() throws Exception {
		confirmMint();
		String first = transfer(alice, bob, "key-1").andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();

		open(alice).andExpect(status().isNotFound());
		open(bob).andExpect(status().isOk()).andExpect(jsonPath("$.cards.length()").value(CARDS));
		String again = transfer(alice, bob, "key-1").andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();

		assertThat(again).contains(jdbc.queryForObject("SELECT transfer_id::text FROM pack_transfer WHERE pack_id = ?",
				String.class, order.packId()));
		assertThat(again).contains("\"packId\"");
		assertThat(first).contains(order.packId().toString());
		assertThat(transfers()).isOne();
		assertThat(events()).isOne();
	}

	@Test
	void theSameKeyForSomethingElseIsRefused() throws Exception {
		confirmMint();
		transfer(alice, bob, "key-1").andExpect(status().isOk());

		transfer(alice, carol, "key-1").andExpect(status().isConflict());
		as(alice, post(PACKS + "/" + UUID.randomUUID() + "/transfer").header("Idempotency-Key", "key-1")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"recipientCollectorId\":\"" + bob.collectorId() + "\"}"))
				.andExpect(status().isConflict());

		assertThat(holderCounts(bob)).isEqualTo(CARDS);
		assertThat(transfers()).isOne();
	}

	@Test
	void aPackMovesOnAndItsTransfersKeepTheirOrder() throws Exception {
		confirmMint();
		transfer(alice, bob, "key-1").andExpect(status().isOk());
		transfer(bob, carol, "key-1").andExpect(status().isConflict());
		jdbc.update("UPDATE pack_transfer SET chain_status = 'CONFIRMED' WHERE pack_id = ?", order.packId());
		transfer(bob, carol, "key-1").andExpect(status().isOk());

		assertThat(holderCounts(carol)).isEqualTo(CARDS);
		assertThat(jdbc.queryForList("SELECT sequence_no FROM pack_transfer WHERE pack_id = ? ORDER BY created_at",
				Integer.class, order.packId())).containsExactly(1, 2);
	}

	@Test
	void anIneligibleOrUnknownRecipientGetsTheSameAnswer() throws Exception {
		confirmMint();
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", bob.collectorId());

		String suspended = transfer(alice, bob, "key-1").andExpect(status().isUnprocessableContent())
				.andReturn().getResponse().getContentAsString();
		String unknown = transfer(alice, new Collector(null, UUID.randomUUID()), "key-2")
				.andExpect(status().isUnprocessableContent())
				.andReturn().getResponse().getContentAsString();

		assertThat(suspended).isEqualTo(unknown);
		assertThat(holderCounts(alice)).isEqualTo(CARDS);
		assertThat(transfers()).isZero();
		assertThat(events()).isZero();
	}

	@Test
	void onlyAnEligibleHolderTransfers() throws Exception {
		transfer(bob, carol, "key-1").andExpect(status().isNotFound());
		transfer(alice, alice, "key-2").andExpect(status().isBadRequest());
		mockMvc.perform(post(PACKS + "/" + order.packId() + "/transfer").header("Idempotency-Key", "k")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"recipientCollectorId\":\"" + bob.collectorId() + "\"}"))
				.andExpect(status().isForbidden());
		as(alice, post(PACKS + "/" + order.packId() + "/transfer").contentType(MediaType.APPLICATION_JSON)
				.content("{\"recipientCollectorId\":\"" + bob.collectorId() + "\"}"))
				.andExpect(status().isBadRequest());
		transfer(alice, bob, " ").andExpect(status().isBadRequest());
		transfer(alice, bob, "k".repeat(101)).andExpect(status().isBadRequest());
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", alice.collectorId());
		transfer(alice, bob, "key-3").andExpect(status().isForbidden());

		assertThat(holderCounts(alice)).isEqualTo(CARDS);
		assertThat(transfers()).isZero();
	}

	@Test
	void oneFrozenCardKeepsEveryCardWhereItIs() throws Exception {
		confirmMint();
		jdbc.update("""
				UPDATE adc SET asset_status = 'FROZEN'
				WHERE adc_id = (SELECT adc_id FROM pack_adc WHERE pack_id = ? AND position = 2)
				""", order.packId());

		transfer(alice, bob, "key-1").andExpect(status().isConflict());

		assertThat(holderCounts(alice)).isEqualTo(CARDS);
		assertThat(transfers()).isZero();
	}

	@Test
	void aPackStillBeingMintedCannotBeTransferred() throws Exception {
		transfer(alice, bob, "key-1").andExpect(status().isConflict())
				.andExpect(content().string("This pack is still being confirmed. You can transfer it once that is done."));
		// and says nothing about whether the recipient exists
		transfer(alice, new Collector(null, UUID.randomUUID()), "key-2").andExpect(status().isConflict());

		assertThat(holderCounts(alice)).isEqualTo(CARDS);
		assertThat(transfers()).isZero();
		assertThat(events()).isZero();

		// the refusal does not use up the key
		confirmMint();
		transfer(alice, bob, "key-1").andExpect(status().isOk());
		assertThat(holderCounts(bob)).isEqualTo(CARDS);
	}

	@Test
	void oneCardStillBeingMintedKeepsEveryCardWhereItIs() throws Exception {
		jdbc.update("""
				UPDATE adc SET mint_status = 'CONFIRMED', issuance_status = 'ISSUED', issued_at = now()
				WHERE adc_id IN (SELECT adc_id FROM pack_adc WHERE pack_id = ? AND position <> 2)
				""", order.packId());

		transfer(alice, bob, "key-1").andExpect(status().isConflict())
				.andExpect(content().string("This pack is still being confirmed. You can transfer it once that is done."));

		assertThat(holderCounts(alice)).isEqualTo(CARDS);
		assertThat(transfers()).isZero();
	}

	@Test
	void anOpenedPackCannotBeTransferred() throws Exception {
		confirmMint();
		open(alice).andExpect(status().isOk());

		transfer(alice, bob, "key-1").andExpect(status().isNotFound());
		// and says nothing about whether the recipient exists
		transfer(alice, new Collector(null, UUID.randomUUID()), "key-2").andExpect(status().isNotFound());

		assertThat(holderCounts(alice)).isEqualTo(CARDS);
		// once opened, its cards are ordinary ADCs
		ledger.transfer(card(1), bob.collectorId(), null, AcquisitionType.TRANSFER, Instant.now());
		assertThat(holderCounts(bob)).isOne();
	}

	@Test
	void aPackWhoseMoneyWentBackCannotBeTransferred() throws Exception {
		confirmMint();
		UUID attemptId = jdbc.queryForObject("""
				SELECT a.attempt_id FROM payment_attempt a JOIN purchase_order o ON o.transaction_id = a.transaction_id
				WHERE o.order_id = ?
				""", UUID.class, order.orderId());
		purchases.onProviderEvent(provider.forge("refund", attemptId, PaymentEventType.REFUNDED, 499, "USD"));

		transfer(alice, new Collector(null, UUID.randomUUID()), "key-2").andExpect(status().isConflict());
		transfer(alice, bob, "key-1").andExpect(status().isConflict());

		assertThat(holderCounts(alice)).isEqualTo(CARDS);
	}

	@Test
	void oneCardOfASealedPackCannotMoveOrBeRemovedOnItsOwn() {
		UUID adcId = jdbc.queryForObject("SELECT adc_id FROM pack_adc WHERE pack_id = ? AND position = 1", UUID.class,
				order.packId());

		assertThatThrownBy(() -> ledger.transfer(adcId, bob.collectorId(), null, AcquisitionType.TRANSFER,
				Instant.now())).isInstanceOf(SealedPackAdcTransferException.class);
		assertThatThrownBy(() -> ledger.closeWithoutSuccessor(adcId, OwnershipStatus.REVOKED, Instant.now()))
				.isInstanceOf(SealedPackAdcTransferException.class);
		assertThat(holderCounts(alice)).isEqualTo(CARDS);
	}

	@Test
	void aTransferRecordIsWrittenOnce() throws Exception {
		confirmMint();
		transfer(alice, bob, "key-1").andExpect(status().isOk());

		assertThatThrownBy(() -> jdbc.update("UPDATE pack_transfer SET to_collector_id = ? WHERE pack_id = ?",
				carol.collectorId(), order.packId())).isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbc.update("DELETE FROM pack_transfer WHERE pack_id = ?", order.packId()))
				.isInstanceOf(DataAccessException.class);
		assertThat(jdbc.update("UPDATE pack_transfer SET chain_status = 'CONFIRMED' WHERE pack_id = ?",
				order.packId())).isOne();
		as(bob, get(PACKS)).andExpect(jsonPath("$.items[0].transferConfirming").value(false));
	}

	@Test
	void repeatsSentTogetherMoveItOnce() throws Exception {
		confirmMint();
		List<Integer> results = together(() -> transfer(alice, bob, "key-1"), () -> transfer(alice, bob, "key-1"),
				() -> transfer(alice, bob, "key-1"), () -> transfer(alice, bob, "key-1"));

		assertThat(results).containsOnly(200);
		assertThat(transfers()).isOne();
		assertThat(events()).isOne();
	}

	@Test
	void twoRecipientsAtOnceGetItOnlyOnce() throws Exception {
		confirmMint();
		List<Integer> results = together(() -> transfer(alice, bob, "key-1"), () -> transfer(alice, carol, "key-2"));

		assertThat(results).containsExactlyInAnyOrder(200, 404);
		assertThat(holderCounts(bob) + holderCounts(carol)).isEqualTo(CARDS);
		assertThat(holderCounts(bob) % CARDS).isZero();
		assertThat(transfers()).isOne();
	}

	@Test
	void openingAndTransferringAtOnceDoOnlyOneOfThem() throws Exception {
		confirmMint();

		List<Integer> results = together(() -> open(alice), () -> transfer(alice, bob, "key-1"));

		assertThat(results).containsExactlyInAnyOrder(200, 404);
		assertThat(transfers() + ("OPENED".equals(packStatus()) ? 1 : 0)).isOne();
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

	/** What PK-34's confirmed mint will do. */
	private void confirmMint() {
		jdbc.update("""
				UPDATE adc SET mint_status = 'CONFIRMED', issuance_status = 'ISSUED', issued_at = now()
				WHERE brand_id = ?
				""", brandId);
	}

	private ResultActions transfer(Collector sender, Collector recipient, String key) throws Exception {
		return as(sender, post(PACKS + "/" + order.packId() + "/transfer").header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"recipientCollectorId\":\"" + recipient.collectorId() + "\"}"));
	}

	private ResultActions open(Collector collector) throws Exception {
		return as(collector, post(PACKS + "/" + order.packId() + "/open"));
	}

	private ResultActions as(Collector collector, MockHttpServletRequestBuilder request) throws Exception {
		return mockMvc.perform(request.header("Authorization", "Bearer " + collector.token()));
	}

	private String packStatus() {
		return jdbc.queryForObject("SELECT pack_status FROM pack WHERE pack_id = ?", String.class, order.packId());
	}

	private int holderCounts(Collector collector) {
		return jdbc.queryForObject("""
				SELECT count(*) FROM ownership_record o JOIN pack_adc pa ON pa.adc_id = o.adc_id
				WHERE pa.pack_id = ? AND o.collector_id = ? AND o.valid_to IS NULL
				""", Integer.class, order.packId(), collector.collectorId());
	}

	private UUID card(int position) {
		return jdbc.queryForObject("SELECT adc_id FROM pack_adc WHERE pack_id = ? AND position = ?", UUID.class,
				order.packId(), position);
	}

	private int transfers() {
		return jdbc.queryForObject("SELECT count(*) FROM pack_transfer WHERE pack_id = ?", Integer.class,
				order.packId());
	}

	private int events() {
		return jdbc.queryForObject(
				"SELECT count(*) FROM outbox_event WHERE event_type = 'pack.transferred' AND aggregate_id = ?",
				Integer.class, order.packId());
	}

	private Collector registerCollector() throws Exception {
		String email = "move-" + UUID.randomUUID() + "@example.com";
		String response = mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Mover", "password": "Abc12345!"}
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
