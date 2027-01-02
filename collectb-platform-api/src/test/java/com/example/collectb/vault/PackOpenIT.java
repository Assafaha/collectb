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

/** PK-32: a sealed pack shows nothing of its contents, and only its holder can open it, once. */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.commerce.purchase.recovery-enabled=false", "collectb.commerce.reconciliation.enabled=false", "collectb.pack-mint.enabled=false", "collectb.pack-transfer.enabled=false" })
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class PackOpenIT {

	private static final String PACKS = "/api/v1/collectors/me/packs";
	private static final String VAULT = "/api/v1/collectors/me/adcs";
	private static final int CARDS = 3;

	@Autowired
	private com.example.collectb.collector.service.CollectorEligibilityPolicy eligibility;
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
	private com.example.collectb.adc.service.PackMintService mints;
	@Autowired
	private com.example.collectb.custody.service.CustodyPort custody;
	@Autowired
	private com.example.collectb.blockchain.service.BlockchainPort blockchain;
	@Autowired
	private com.example.collectb.blockchain.provider.ChainProvider chain;
	@Autowired
	private com.example.collectb.blockchain.provider.SandboxChainScenario scenario;

	private record Collector(String token, UUID collectorId) {
	}

	private PackFixtures fixtures;
	private UUID brandId;
	private UUID definition;
	private List<UUID> templates;
	private Collector alice;
	private Collector bob;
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
		definition = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null,
				new Slot(2, templates.get(0), templates.get(1)), new Slot(1, templates.get(2)));
		alice = registerCollector();
		bob = registerCollector();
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
		jdbc.update("DELETE FROM blockchain_token WHERE adc_id IN " + adcs);
		jdbc.update("DELETE FROM blockchain_mint_request WHERE request_key LIKE 'pack-mint:%' AND NOT EXISTS "
				+ "(SELECT 1 FROM blockchain_token t WHERE t.request_key = blockchain_mint_request.request_key)");
		jdbc.update("DELETE FROM pack_mint_item WHERE pack_id IN " + packs);
		jdbc.update("DELETE FROM pack_mint WHERE pack_id IN " + packs);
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
	void aSealedPackShowsOnlyHowManyCardsItHolds() throws Exception {
		String body = as(alice, get(PACKS)).andExpect(status().isOk())
				.andExpect(jsonPath("$.totalItems").value(1))
				.andExpect(jsonPath("$.items[0].packId").value(order.packId().toString()))
				.andExpect(jsonPath("$.items[0].cardCount").value(CARDS))
				.andExpect(jsonPath("$.items[0].openable").value(false))
				.andReturn().getResponse().getContentAsString();

		assertThat(body).doesNotContain("template", "serial", "adcId", "rarity");
		templates.forEach(t -> assertThat(body).doesNotContain(t.toString()));
		templates.forEach(t -> assertThat(body).doesNotContain(jdbc.queryForObject(
				"SELECT display_name FROM collectible_template WHERE template_id = ?", String.class, t)));
		mockMvc.perform(get(PACKS)).andExpect(status().isUnauthorized());
		as(alice, get(VAULT)).andExpect(jsonPath("$.totalItems").value(0));
		as(bob, get(PACKS)).andExpect(jsonPath("$.totalItems").value(0));
	}

	@Test
	void aPackStillBeingConfirmedCannotBeOpened() throws Exception {
		String body = open(alice, order.packId()).andExpect(status().isConflict())
				.andReturn().getResponse().getContentAsString();

		templates.forEach(t -> assertThat(body).doesNotContain(t.toString()));
		assertThat(packStatus()).isEqualTo("SEALED");
		assertThat(openedEvents()).isZero();
	}

	@Test
	void oneUnconfirmedCardKeepsThePackSealed() throws Exception {
		confirmMint();
		jdbc.update("""
				UPDATE adc SET issuance_status = 'PENDING_ISSUANCE', mint_status = 'SUBMITTED', issued_at = NULL
				WHERE adc_id = (SELECT adc_id FROM pack_adc WHERE pack_id = ? AND position = 1)
				""", order.packId());

		as(alice, get(PACKS)).andExpect(jsonPath("$.items[0].openable").value(false));
		open(alice, order.packId()).andExpect(status().isConflict());
		assertThat(packStatus()).isEqualTo("SEALED");
	}

	@Test
	void onlyTheHolderOpensAndOpeningAgainReturnsTheSameCards() throws Exception {
		confirmMint();
		as(alice, get(PACKS)).andExpect(jsonPath("$.items[0].openable").value(true));
		open(bob, order.packId()).andExpect(status().isNotFound());
		open(alice, UUID.randomUUID()).andExpect(status().isNotFound());
		assertThat(packStatus()).isEqualTo("SEALED");

		String first = open(alice, order.packId()).andExpect(status().isOk())
				.andExpect(jsonPath("$.cards.length()").value(CARDS))
				.andReturn().getResponse().getContentAsString();
		String again = open(alice, order.packId()).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();

		assertThat(again).isEqualTo(first);
		templates.forEach(t -> assertThat(first).contains(t.toString()));
		assertThat(packStatus()).isEqualTo("OPENED");
		open(bob, order.packId()).andExpect(status().isNotFound());
		as(alice, get(PACKS)).andExpect(jsonPath("$.totalItems").value(0));
		as(alice, get(VAULT)).andExpect(jsonPath("$.totalItems").value(CARDS));
		assertThat(openedEvents()).isOne();
		assertThat(jdbc.queryForList("""
				SELECT jsonb_object_keys(payload) FROM outbox_event WHERE event_type = 'pack.opened' AND aggregate_id = ?
				""", String.class, order.packId())).containsExactly("packId");
	}

	@Test
	void manyOpensAtOnceOpenItOnce() throws Exception {
		confirmMint();
		ExecutorService pool = Executors.newFixedThreadPool(4);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Integer>> calls = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			calls.add(pool.submit(() -> {
				start.await();
				return open(alice, order.packId()).andReturn().getResponse().getStatus();
			}));
		}
		start.countDown();
		for (Future<Integer> call : calls) {
			assertThat(call.get(60, TimeUnit.SECONDS)).isEqualTo(200);
		}
		pool.shutdown();

		assertThat(openedEvents()).isOne();
	}

	@Test
	void aPackThatChangedHandsIsOpenedByItsNewHolder() throws Exception {
		confirmMint();
		jdbc.update("""
				UPDATE ownership_record SET collector_id = ? WHERE adc_id IN (SELECT adc_id FROM adc WHERE brand_id = ?)
				""", bob.collectorId(), brandId);

		open(alice, order.packId()).andExpect(status().isNotFound());
		as(bob, get(PACKS)).andExpect(jsonPath("$.totalItems").value(1));
		open(bob, order.packId()).andExpect(status().isOk());
	}

	@Test
	void aPackWhoseCardsNoLongerMatchTheDrawStaysSealed() throws Exception {
		confirmMint();
		jdbc.update("UPDATE adc SET serial = serial + 100 WHERE brand_id = ?", brandId);

		String body = open(alice, order.packId()).andExpect(status().isConflict())
				.andReturn().getResponse().getContentAsString();

		templates.forEach(t -> assertThat(body).doesNotContain(t.toString()));
		assertThat(packStatus()).isEqualTo("SEALED");
	}

	@Test
	void aSuspendedCollectorCannotOpen() throws Exception {
		confirmMint();
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", alice.collectorId());
		open(alice, order.packId()).andExpect(status().isForbidden());

		assertThat(packStatus()).isEqualTo("SEALED");
	}

	@Test
	void aPackWhoseMoneyWentBackCannotBeOpened() throws Exception {
		confirmMint();
		UUID attemptId = jdbc.queryForObject("""
				SELECT a.attempt_id FROM payment_attempt a JOIN purchase_order o ON o.transaction_id = a.transaction_id
				WHERE o.order_id = ?
				""", UUID.class, order.orderId());
		purchases.onProviderEvent(provider.forge("refund", attemptId, PaymentEventType.REFUNDED, 499, "USD"));

		open(alice, order.packId()).andExpect(status().isConflict());

		assertThat(packStatus()).isEqualTo("SEALED");
		assertThat(openedEvents()).isZero();
	}

	private com.example.collectb.packmint.PackMintOrchestrator orchestrator() {
		return new com.example.collectb.packmint.PackMintOrchestrator(mints, custody, blockchain, eligibility, java.time.Duration.ofHours(1));
	}

	private com.example.collectb.blockchain.provider.SandboxChainProvider sandbox() {
		return (com.example.collectb.blockchain.provider.SandboxChainProvider) chain;
	}

	private int issuedCards() {
		return jdbc.queryForObject("SELECT count(*) FROM adc WHERE brand_id = ? AND issuance_status = 'ISSUED' "
				+ "AND mint_status = 'CONFIRMED'", Integer.class, brandId);
	}

	private String mintStatus(int attempt) {
		return jdbc.queryForObject("SELECT mint_status FROM pack_mint WHERE pack_id = ? AND attempt = ?", String.class,
				order.packId(), attempt);
	}

	/** Runs the pack mint until nothing changes any more, mining blocks in between. */
	private void mintToTheEnd() {
		var run = orchestrator();
		for (int i = 0; i < 12; i++) {
			run.runOnce();
			sandbox().mine(1);
		}
	}

	@Test
	void aBoughtPackIsMintedAsOneBatchAndThenOpens() throws Exception {
		scenario.reset();
		mints.request(order.packId());
		mintToTheEnd();
		assertThat(issuedCards()).isEqualTo(CARDS);
		assertThat(mintStatus(1)).isEqualTo("CONFIRMED");
		assertThat(jdbc.queryForObject("SELECT count(DISTINCT request_key) FROM blockchain_token t JOIN adc a ON a.adc_id = t.adc_id "
				+ "WHERE a.brand_id = ?", Integer.class, brandId)).as("one batch for the pack").isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT count(DISTINCT authenticity_hash) FROM registry_entry r JOIN adc a "
				+ "ON a.adc_id = r.adc_id WHERE a.brand_id = ?", Integer.class, brandId)).isEqualTo(CARDS);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id = ? AND payload::text ~ '[0-9a-f]{64}'",
				Integer.class, order.packId())).as("no hash or salt in events").isZero();
		open(alice, order.packId()).andExpect(status().isOk());
	}

	/** The chain numbers tokens in batch order, so draw order would show a sealed pack's slots, and so its rarities. */
	@Test
	void theBatchOrderSaysNothingAboutTheDraw() {
		scenario.reset();
		// the draw runs exactly against the id order, so a batch in draw order can never pass by luck
		PackRecordForger.run(jdbc, """
				CREATE TEMP TABLE redrawn ON COMMIT DROP AS
				SELECT p.pack_id, p.position, c.adc_id
				FROM (SELECT pack_id, position, row_number() OVER (ORDER BY position) AS n FROM pack_adc WHERE pack_id = '%1$s') p
				JOIN (SELECT adc_id, row_number() OVER (ORDER BY adc_id DESC) AS n FROM pack_adc WHERE pack_id = '%1$s') c
				ON c.n = p.n""".formatted(order.packId()),
				"DELETE FROM pack_adc WHERE pack_id = '" + order.packId() + "'",
				"INSERT INTO pack_adc (pack_id, position, adc_id) SELECT pack_id, position, adc_id FROM redrawn");
		List<UUID> byId = jdbc.queryForList("SELECT adc_id FROM pack_adc WHERE pack_id = ? ORDER BY adc_id", UUID.class,
				order.packId());
		assertThat(byId).as("ids are random, not made in the order of the draw").allMatch(id -> id.version() == 4);

		mints.request(order.packId());
		mintToTheEnd();

		assertThat(jdbc.queryForList("SELECT adc_id FROM blockchain_token WHERE request_key = ? ORDER BY batch_position",
				UUID.class, "pack-mint:" + order.packId())).hasSize(CARDS).isEqualTo(byId);
	}

	@Test
	void aRepeatedRequestStartsOneAttempt() {
		mints.request(order.packId());
		mints.request(order.packId());
		assertThat(jdbc.queryForObject("SELECT count(*) FROM pack_mint WHERE pack_id = ?", Integer.class, order.packId()))
				.isEqualTo(1);
	}

	@Test
	void aCrashAfterTheChainAcceptedLeavesAPendingBatchThatTheNextRunFinishes() throws Exception {
		scenario.reset();
		scenario.failAfterSubmitNext(1);
		mints.request(order.packId());
		orchestrator().runOnce();
		assertThat(mintStatus(1)).as("stored, not yet known to be accepted").isEqualTo("SUBMITTING");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM adc WHERE brand_id = ? AND mint_status = 'SUBMITTED'",
				Integer.class, brandId)).isEqualTo(CARDS);
		assertThat(blockchain.findMintBatch("pack-mint:" + order.packId())).isPresent();
		mintToTheEnd();
		assertThat(issuedCards()).isEqualTo(CARDS);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_token t JOIN adc a ON a.adc_id = t.adc_id "
				+ "WHERE a.brand_id = ?", Integer.class, brandId)).as("no duplicate tokens").isEqualTo(CARDS);
	}

	@Test
	void aBatchThatFailedOnTheChainIsRetriedUnderANewKeyWithoutDuplicateTokens() throws Exception {
		scenario.reset();
		scenario.failOnChainNext(1);
		mints.request(order.packId());
		mintToTheEnd();
		assertThat(mintStatus(1)).isEqualTo("FAILED");
		assertThat(mintStatus(2)).isEqualTo("CONFIRMED");
		assertThat(issuedCards()).isEqualTo(CARDS);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_token t JOIN adc a ON a.adc_id = t.adc_id "
				+ "WHERE a.brand_id = ? AND t.mint_state <> 'FAILED'", Integer.class, brandId)).isEqualTo(CARDS);
		// both mints of a card sent the hash of its one passport version (A-10)
		assertThat(jdbc.queryForList("""
				SELECT t.passport_hash = v.snapshot_hash FROM blockchain_token t JOIN adc a ON a.adc_id = t.adc_id
				LEFT JOIN digital_passport p ON p.adc_id = t.adc_id
				LEFT JOIN digital_passport_version v ON v.passport_id = p.passport_id
				WHERE a.brand_id = ?
				""", Boolean.class, brandId)).hasSizeGreaterThan(CARDS).containsOnly(true);
		open(alice, order.packId()).andExpect(status().isOk());
	}

	/** The passport exists while the pack is sealed, and its hash is public (PK-04, A-10). */
	@Test
	void thePassportOfASealedCardDoesNotSayWhichCardItIs() {
		mints.request(order.packId());
		mints.prepare(order.packId(), 1);

		var rows = jdbc.queryForList("""
				SELECT v.snapshot, a.template_id::text AS template, a.brand_id::text AS brand,
					encode(r.proof_salt, 'hex') AS salt, m.public_token AS token, a.initial_collector_id::text AS collector
				FROM pack_adc c JOIN adc a ON a.adc_id = c.adc_id JOIN registry_entry r ON r.adc_id = a.adc_id
				JOIN card_metadata m ON m.adc_id = a.adc_id JOIN digital_passport p ON p.adc_id = a.adc_id
				JOIN digital_passport_version v ON v.passport_id = p.passport_id WHERE c.pack_id = ?
				""", order.packId());
		assertThat(rows).hasSize(CARDS);
		for (var row : rows) {
			assertThat((String) row.get("snapshot")).doesNotContain(order.packId().toString(),
					(String) row.get("template"), (String) row.get("brand"), (String) row.get("salt"),
					(String) row.get("token"), (String) row.get("collector"))
					.doesNotContainIgnoringCase("serial");
		}
	}

	@Test
	void aCardWhoseIssuanceHashWasChangedIsNotMinted() {
		mints.request(order.packId());
		mints.prepare(order.packId(), 1);
		com.example.collectb.pack.PackRecordForger.run(jdbc, "UPDATE registry_entry SET authenticity_hash = repeat('f', 64) "
				+ "WHERE adc_id = (SELECT adc_id FROM pack_adc WHERE pack_id = '" + order.packId() + "' AND position = 1)");

		org.assertj.core.api.Assertions.assertThatThrownBy(() -> mints.cards(order.packId(), 1))
				.isInstanceOf(IllegalStateException.class);
	}

	/** With another salt, or with none, the hash cannot be recomputed from the card. */
	@Test
	void aCardWhoseRegistryEntryIsNotItsOwnIsNotMinted() {
		mints.request(order.packId());
		for (String salt : new String[] { "decode(repeat('01', 32), 'hex')", "NULL" }) {
			com.example.collectb.pack.PackRecordForger.run(jdbc, "DELETE FROM registry_entry",
					"INSERT INTO registry_entry (adc_id, authenticity_hash, proof_salt) SELECT adc_id, repeat('f', 64), " + salt
							+ " FROM pack_adc WHERE pack_id = '" + order.packId() + "' AND position = 1");

			org.assertj.core.api.Assertions.assertThatThrownBy(() -> mints.prepare(order.packId(), 1))
					.isInstanceOf(IllegalStateException.class).hasMessageContaining("does not match the card");
		}
		assertThat(mintStatus(1)).isEqualTo("PENDING");
	}

	/** D-01. An open edition has a counter and no row per serial, so there is nothing to confirm for its card. */
	@Test
	void theSerialsOfMintedCardsAreConfirmed() {
		scenario.reset();
		UUID open = templates.get(2);
		jdbc.update("DELETE FROM edition_serial WHERE template_id = ?", open);
		editions.provisionCounter(open, null);
		mints.request(order.packId());
		mintToTheEnd();

		assertThat(issuedCards()).isEqualTo(CARDS);
		assertThat(jdbc.queryForList("""
				SELECT s.status FROM edition_serial s JOIN adc a ON a.adc_id = s.adc_id WHERE a.brand_id = ?
				""", String.class, brandId)).hasSize(CARDS - 1).containsOnly("CONFIRMED");
	}

	@Test
	void aPartialAnswerSettlesEachCardOnceAndTheRestLater() {
		mints.request(order.packId());
		var cards = mints.prepare(order.packId(), 1);
		assertThat(cards).hasSize(CARDS);
		var first = java.util.Map.of(cards.get(0).adcId(), com.example.collectb.adc.service.PackMintService.Outcome.CONFIRMED);
		mints.apply(order.packId(), 1, first);
		mints.apply(order.packId(), 1, first);
		assertThat(issuedCards()).isEqualTo(1);
		assertThat(mintStatus(1)).isEqualTo("SUBMITTING");
		var all = new java.util.HashMap<java.util.UUID, com.example.collectb.adc.service.PackMintService.Outcome>();
		cards.forEach(card -> all.put(card.adcId(), com.example.collectb.adc.service.PackMintService.Outcome.CONFIRMED));
		mints.apply(order.packId(), 1, all);
		mints.apply(order.packId(), 1, all);
		assertThat(issuedCards()).isEqualTo(CARDS);
		assertThat(mintStatus(1)).isEqualTo("CONFIRMED");
	}

	@Test
	void aLateAnswerForAReplacedAttemptChangesNothing() {
		var failed = new java.util.HashMap<java.util.UUID, com.example.collectb.adc.service.PackMintService.Outcome>();
		var confirmed = new java.util.HashMap<java.util.UUID, com.example.collectb.adc.service.PackMintService.Outcome>();
		mints.request(order.packId());
		mints.prepare(order.packId(), 1).forEach(card -> {
			failed.put(card.adcId(), com.example.collectb.adc.service.PackMintService.Outcome.FAILED);
			confirmed.put(card.adcId(), com.example.collectb.adc.service.PackMintService.Outcome.CONFIRMED);
		});
		mints.apply(order.packId(), 1, failed);
		assertThat(mintStatus(1)).isEqualTo("FAILED");
		assertThat(mintStatus(2)).isEqualTo("PENDING");
		mints.prepare(order.packId(), 2);
		mints.apply(order.packId(), 1, failed); // a slow caller of the first attempt
		assertThat(jdbc.queryForObject("SELECT count(*) FROM adc WHERE brand_id = ? AND mint_status = 'SUBMITTED'",
				Integer.class, brandId)).as("the second attempt's cards are untouched").isEqualTo(CARDS);
		mints.apply(order.packId(), 2, confirmed);
		assertThat(issuedCards()).isEqualTo(CARDS);
		assertThat(mintStatus(2)).isEqualTo("CONFIRMED");
	}

	@Test
	void aPendingAttemptOfAVoidedPackIsCancelledWithoutAWallet() {
		mints.request(order.packId());
		PackRecordForger.run(jdbc, "UPDATE pack SET pack_status = 'VOIDED' WHERE pack_id = '" + order.packId() + "'");
		try {
			orchestrator().runOnce();
			assertThat(mintStatus(1)).isEqualTo("CANCELLED");
		}
		finally {
			PackRecordForger.run(jdbc, "UPDATE pack SET pack_status = 'SEALED' WHERE pack_id = '" + order.packId() + "'");
		}
	}

	@Test
	void aVoidedPackIsNeverMinted() {
		PackRecordForger.run(jdbc, "UPDATE pack SET pack_status = 'VOIDED' WHERE pack_id = '" + order.packId() + "'");
		try {
			mints.request(order.packId());
		assertThat(jdbc.queryForObject("SELECT count(*) FROM pack_mint WHERE pack_id = ?", Integer.class, order.packId()))
				.isZero();
		}
		finally {
			PackRecordForger.run(jdbc, "UPDATE pack SET pack_status = 'SEALED' WHERE pack_id = '" + order.packId() + "'");
		}
	}

	/** What PK-34's confirmed mint will do. */
	private void confirmMint() {
		jdbc.update("""
				UPDATE adc SET mint_status = 'CONFIRMED', issuance_status = 'ISSUED', issued_at = now()
				WHERE brand_id = ?
				""", brandId);
	}

	private ResultActions open(Collector collector, UUID packId) throws Exception {
		return as(collector, post(PACKS + "/" + packId + "/open"));
	}

	private ResultActions as(Collector collector,
			org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) throws Exception {
		return mockMvc.perform(request.header("Authorization", "Bearer " + collector.token()));
	}

	private String packStatus() {
		return jdbc.queryForObject("SELECT pack_status FROM pack WHERE pack_id = ?", String.class, order.packId());
	}

	private int openedEvents() {
		return jdbc.queryForObject(
				"SELECT count(*) FROM outbox_event WHERE event_type = 'pack.opened' AND aggregate_id = ?",
				Integer.class, order.packId());
	}

	private Collector registerCollector() throws Exception {
		String email = "open-" + UUID.randomUUID() + "@example.com";
		String response = mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Opener", "password": "Abc12345!"}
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
