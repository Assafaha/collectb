package com.example.collectb.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
import com.example.collectb.adc.service.PackMintService;
import com.example.collectb.blockchain.provider.ChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainScenario;
import com.example.collectb.blockchain.service.BlockchainReconciler;
import com.example.collectb.commerce.mock.MockPaymentProvider;
import com.example.collectb.commerce.service.CheckoutHoldService;
import com.example.collectb.commerce.service.HoldOrder;
import com.example.collectb.commerce.service.PaymentEventRouter;
import com.example.collectb.commerce.service.PurchaseService;
import com.example.collectb.commerce.service.RawProviderEvent;
import com.example.collectb.commerce.service.TradeService;
import com.example.collectb.pack.PackFixtures;
import com.example.collectb.pack.PackFixtures.Slot;
import com.example.collectb.pack.PackRecordForger;
import com.example.collectb.packmint.PackMintOrchestrator;
import com.example.collectb.packmint.PackTransferOrchestrator;

import com.example.collectb.cardtransfer.CardTransferOrchestrator;
import com.example.collectb.market.service.BidService;

/**
 * Three collectors and one minted pack, for the tests of bids and sales between collectors. The chain moves only when a
 * test mines, and the jobs are stepped by hand.
 */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.commerce.purchase.recovery-enabled=false", "collectb.commerce.reconciliation.enabled=false", "collectb.commerce.trade.recovery-enabled=false",
		"collectb.pack-mint.enabled=true", "collectb.pack-mint.interval=PT24H", "collectb.pack-transfer.enabled=true",
		"collectb.pack-transfer.interval=PT24H", "collectb.card-transfer.enabled=true", "collectb.card-gift.expiry-interval=PT24H",
		"collectb.card-transfer.interval=PT24H", "collectb.market.enabled=true", "collectb.market.requests-per-minute=60", "collectb.market.expiry-interval=PT24H",
		"collectb.blockchain.reconciliation.enabled=false", "collectb.blockchain.sandbox.block-time=PT0S" })
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
abstract class MarketScenario {

	static final String ME = "/api/v1/collectors/me";
	static final int CARDS = 3;

	@Autowired
	MockMvc mockMvc;
	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	EditionAllocationService editions;
	@Autowired
	CheckoutHoldService holds;
	@Autowired
	PurchaseService purchases;
	@Autowired
	PaymentEventRouter router;
	@Autowired
	TradeService trades;
	@Autowired
	MockPaymentProvider payments;
	@Autowired
	PackMintService mints;
	@Autowired
	PackMintOrchestrator minting;
	@Autowired
	PackTransferOrchestrator packTransfers;
	@Autowired
	CardTransferOrchestrator transfers;
	@Autowired
	BidService bids;
	@Autowired
	BlockchainReconciler reconciler;
	@Autowired
	ChainProvider chain;
	@Autowired
	SandboxChainScenario scenario;

	record Collector(String token, UUID collectorId) {
	}

	PackFixtures fixtures;
	UUID brandId;
	List<UUID> templates;
	Collector alice;
	Collector bob;
	Collector carol;
	HoldOrder order;

	@BeforeEach
	void buyAndMintAPack() throws Exception {
		scenario.reset();
		payments.reset();
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		UUID collectionId = fixtures.collection(brandId, "PUBLISHED");
		jdbc.update("""
				INSERT INTO brand_commercial_terms (terms_id, brand_id, effective_from, hold_minutes, platform_fee_bps,
					payout_schedule, payout_currency, minimum_payout_minor, reserve_days, created_by_user_id, created_at)
				VALUES (?, ?, now() - interval '1 day', 25, 750, 'MONTHLY', 'USD', 1000, 14, ?, now())
				""", UUID.randomUUID(), brandId, fixtures.user());
		templates = IntStream.range(0, CARDS).mapToObj(i -> fixtures.template(collectionId, "PUBLISHED", 5)).toList();
		UUID definition = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null,
				new Slot(2, templates.get(0), templates.get(1)), new Slot(1, templates.get(2)));
		alice = registerCollector();
		bob = registerCollector();
		carol = registerCollector();
		order = holds.hold(alice.collectorId(), definition, UUID.randomUUID().toString()).order();
		purchases.pay(order.orderId(), alice.collectorId());
		deliverPayments();
		mints.request(order.packId());
		for (int i = 0; i < 10 && !minted(); i++) {
			minting.runOnce();
			sandbox().mine(3);
		}
		assertThat(minted()).as("the pack is minted before it can be opened").isTrue();
	}

	@AfterEach
	void cleanUp() {
		scenario.reset();
		String packs = "(SELECT pack_id FROM pack WHERE brand_id = '" + brandId + "')";
		String adcs = "(SELECT adc_id FROM adc WHERE brand_id = '" + brandId + "')";
		String sales = "(SELECT transaction_id FROM transaction WHERE brand_id = '" + brandId + "')";
		String tokens = "(SELECT token_id FROM blockchain_token WHERE adc_id IN " + adcs + ")";
		jdbc.update("DELETE FROM outbox_event WHERE aggregate_id IN " + packs);
		jdbc.update("DELETE FROM outbox_event WHERE event_type IN ('card.gift-offered', 'card.transferred')");
		PackRecordForger.run(jdbc, "DELETE FROM card_transfer WHERE adc_id IN " + adcs);
		jdbc.update("DELETE FROM outbox_event WHERE event_type = 'bid.opened'");
		PackRecordForger.run(jdbc, "DELETE FROM seller_payout_item WHERE trade_id IN (SELECT trade_id FROM trade_order WHERE adc_id IN "
				+ adcs + ")", "DELETE FROM seller_payout");
		jdbc.update("DELETE FROM trade_payment_event WHERE trade_id IN (SELECT trade_id FROM trade_order WHERE adc_id IN " + adcs + ")");
		templates.forEach(t -> jdbc.update("UPDATE bid SET status = 'WITHDRAWN', ended_at = now(), trade_id = NULL WHERE template_id = ?", t));
		jdbc.update("DELETE FROM trade_order WHERE adc_id IN " + adcs);
		jdbc.update("DELETE FROM bid_answer WHERE adc_id IN " + adcs);
		templates.forEach(t -> jdbc.update("DELETE FROM bid WHERE template_id = ?", t));
		jdbc.update("DELETE FROM card_gift WHERE adc_id IN " + adcs);
		jdbc.update("DELETE FROM card_reservation WHERE adc_id IN " + adcs);
		jdbc.update("DELETE FROM blockchain_event");
		jdbc.update("DELETE FROM blockchain_cursor");
		jdbc.update("DELETE FROM blockchain_transfer_item");
		jdbc.update("DELETE FROM blockchain_transfer");
		jdbc.update("DELETE FROM blockchain_token WHERE token_id IN " + tokens);
		jdbc.update("DELETE FROM blockchain_mint_request r WHERE r.request_key LIKE 'pack-mint:%' AND NOT EXISTS "
				+ "(SELECT 1 FROM blockchain_token t WHERE t.request_key = r.request_key)");
		PackRecordForger.run(jdbc, "DELETE FROM pack_transfer WHERE pack_id IN " + packs,
				"DELETE FROM pack_adc WHERE pack_id IN " + packs);
		jdbc.update("DELETE FROM pack_mint_item WHERE pack_id IN " + packs);
		jdbc.update("DELETE FROM pack_mint WHERE pack_id IN " + packs);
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

	// ---- helpers ----

	/** Hands on what the provider reports, until it has nothing more to say. */
	void deliverPayments() {
		for (List<RawProviderEvent> batch = payments.drainEvents(); !batch.isEmpty(); batch = payments.drainEvents()) {
			batch.forEach(router::onProviderEvent);
		}
	}

	/** Sends what is due, and lets the chain confirm it. */
	void settle() {
		transfers.runOnce();
		sandbox().mine(3);
		transfers.runOnce();
	}

	UUID openAndTakeCard(Collector holder) throws Exception {
		as(holder, post(ME + "/packs/" + order.packId() + "/open")).andExpect(status().isOk());
		return jdbc.queryForObject("SELECT adc_id FROM pack_adc WHERE pack_id = ? AND position = 1", UUID.class,
				order.packId());
	}

	String codeOf(Collector collector) throws Exception {
		return text(as(collector, get(ME + "/code")).andExpect(status().isOk())).split("\"")[3];
	}

	/** The template of the pack's first card. */
	UUID templateInPack() {
		return jdbc.queryForObject("SELECT a.template_id FROM pack_adc p JOIN adc a ON a.adc_id = p.adc_id "
				+ "WHERE p.pack_id = ? AND p.position = 1", UUID.class, order.packId());
	}

	ResultActions place(Collector buyer, UUID template, long price, String key) throws Exception {
		return as(buyer, post(ME + "/bids").header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
				.content("{\"templateId\":\"" + template + "\",\"priceMinor\":" + price + ",\"openDays\":7}"));
	}

	UUID placed(Collector buyer, long price) throws Exception {
		return UUID.fromString(text(place(buyer, templateInPack(), price, UUID.randomUUID().toString())
				.andExpect(status().isOk())).split("\"")[3]);
	}

	ResultActions mine(Collector buyer) throws Exception {
		return as(buyer, get(ME + "/bids")).andExpect(status().isOk());
	}

	String bidShape(Collector buyer) throws Exception {
		return text(mine(buyer));
	}

	ResultActions inbox(Collector owner) throws Exception {
		return as(owner, get(ME + "/bid-inbox")).andExpect(status().isOk());
	}

	ResultActions withdraw(Collector buyer, UUID bid) throws Exception {
		return as(buyer, post(ME + "/bids/" + bid + "/withdraw"));
	}

	ResultActions dismiss(Collector owner, UUID bid) throws Exception {
		return as(owner, post(ME + "/bid-inbox/" + bid + "/dismiss"));
	}

	ResultActions answer(Collector seller, UUID bid, UUID card, long price, long proceeds) throws Exception {
		return as(seller, post(ME + "/bid-inbox/" + bid + "/answers").contentType(MediaType.APPLICATION_JSON).content(
				"{\"adcId\":\"" + card + "\",\"priceMinor\":" + price + ",\"proceedsMinor\":" + proceeds + "}"));
	}

	ResultActions withdrawAnswer(Collector seller, UUID answer) throws Exception {
		return as(seller, post(ME + "/bid-inbox/answers/" + answer + "/withdraw"));
	}

	UUID answerId(UUID bid) {
		return jdbc.queryForObject("SELECT answer_id FROM bid_answer WHERE bid_id = ? AND status = 'OFFERED'", UUID.class,
				bid);
	}

	static String text(ResultActions result) throws Exception {
		return result.andReturn().getResponse().getContentAsString();
	}

	UUID holder(UUID card) {
		return jdbc.queryForObject("SELECT collector_id FROM ownership_record WHERE adc_id = ? AND valid_to IS NULL",
				UUID.class, card);
	}

	String chainStatus(UUID card) {
		return jdbc.queryForObject("SELECT chain_status FROM card_transfer WHERE adc_id = ?", String.class, card);
	}

	String token(UUID card, String column) {
		return jdbc.queryForObject("SELECT " + column + " FROM blockchain_token WHERE adc_id = ?", String.class, card);
	}

	int requests() {
		return jdbc.queryForObject("SELECT count(*) FROM blockchain_transfer", Integer.class);
	}

	SandboxChainProvider sandbox() {
		return (SandboxChainProvider) chain;
	}

	boolean minted() {
		return jdbc.queryForObject("""
				SELECT bool_and(a.issuance_status = 'ISSUED') FROM pack_adc pa JOIN adc a ON a.adc_id = pa.adc_id
				WHERE pa.pack_id = ?
				""", Boolean.class, order.packId());
	}

	interface Call {
		ResultActions perform() throws Exception;
	}

	List<Integer> together(Call... calls) throws Exception {
		CountDownLatch start = new CountDownLatch(1);
		try (ExecutorService pool = Executors.newFixedThreadPool(calls.length)) {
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
			return results;
		}
	}

	ResultActions as(Collector collector,
			MockHttpServletRequestBuilder request) throws Exception {
		return mockMvc.perform(request.header("Authorization", "Bearer " + collector.token()));
	}

	Collector registerCollector() throws Exception {
		String email = "chain-" + UUID.randomUUID() + "@example.com";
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
