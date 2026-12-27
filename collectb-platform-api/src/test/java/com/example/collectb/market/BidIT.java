package com.example.collectb.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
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
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
import com.example.collectb.commerce.model.PaymentEventType;
import com.example.collectb.commerce.service.PurchaseService;
import com.example.collectb.commerce.service.RawProviderEvent;
import com.example.collectb.pack.PackFixtures;
import com.example.collectb.pack.PackFixtures.Slot;
import com.example.collectb.pack.PackRecordForger;
import com.example.collectb.packmint.PackMintOrchestrator;
import com.example.collectb.packmint.PackTransferOrchestrator;

import com.example.collectb.cardtransfer.CardTransferOrchestrator;
import com.example.collectb.market.service.BidService;

/**
 * TR-09: bids for single cards, with a card from an opened pack. What each side may learn matters as much as what
 * happens. The chain moves only when a test mines, and the jobs are stepped by hand.
 */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.commerce.purchase.recovery-enabled=false", "collectb.commerce.reconciliation.enabled=false",
		"collectb.pack-mint.enabled=true", "collectb.pack-mint.interval=PT24H", "collectb.pack-transfer.enabled=true",
		"collectb.pack-transfer.interval=PT24H", "collectb.card-transfer.enabled=true", "collectb.card-gift.expiry-interval=PT24H",
		"collectb.card-transfer.interval=PT24H", "collectb.market.enabled=true", "collectb.market.requests-per-minute=60", "collectb.market.expiry-interval=PT24H",
		"collectb.blockchain.reconciliation.enabled=false", "collectb.blockchain.sandbox.block-time=PT0S" })
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class BidIT {

	private static final String ME = "/api/v1/collectors/me";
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
	private MockPaymentProvider payments;
	@Autowired
	private PackMintService mints;
	@Autowired
	private PackMintOrchestrator minting;
	@Autowired
	private PackTransferOrchestrator packTransfers;
	@Autowired
	private CardTransferOrchestrator transfers;
	@Autowired
	private BidService bids;
	@Autowired
	private BlockchainReconciler reconciler;
	@Autowired
	private ChainProvider chain;
	@Autowired
	private SandboxChainScenario scenario;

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
	void buyAndMintAPack() throws Exception {
		scenario.reset();
		payments.release();
		payments.drainEvents();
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
		for (List<RawProviderEvent> batch = payments.drainEvents(); !batch.isEmpty(); batch = payments.drainEvents()) {
			batch.forEach(purchases::onProviderEvent);
		}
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

	@Test
	void aBidReachesOwnersOnlyThroughCardsTheyCanSell() throws Exception {
		UUID template = templateInPack();
		place(bob, template, 2400, "k1").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OPEN"));
		// the pack is still sealed: neither its owner nor the bidder may learn what is inside
		inbox(alice).andExpect(jsonPath("$.bids").isEmpty());
		String whileSealed = bidShape(bob);

		UUID card = openAndTakeCard(alice);
		inbox(alice).andExpect(jsonPath("$.bids.length()").value(1))
				.andExpect(jsonPath("$.bids[0].priceMinor").value(2400))
				.andExpect(jsonPath("$.bids[0].cards[0].adcId").value(card.toString()));
		inbox(carol).andExpect(jsonPath("$.bids").isEmpty());
		inbox(bob).andExpect(jsonPath("$.bids").isEmpty());
		assertThat(bidShape(bob)).as("the bidder is not told that someone owns it now").isEqualTo(whileSealed);

		// nor does a card on offer as a gift bring the bid
		as(alice, post(ME + "/adcs/" + card + "/gift").header("Idempotency-Key", "g")
				.contentType(MediaType.APPLICATION_JSON).content("{\"recipientCode\":\"" + codeOf(carol) + "\"}"))
				.andExpect(status().isOk());
		inbox(alice).andExpect(jsonPath("$.bids").isEmpty());
		assertThat(jdbc.queryForObject("SELECT payload::text FROM outbox_event WHERE event_type = 'bid.opened'",
				String.class)).matches("\\{\"bidId\": \"[0-9a-f-]{36}\"}");
	}

	@Test
	void anOwnerAnswersWithOneCardAndSeesWhatTheyReceive() throws Exception {
		UUID card = openAndTakeCard(alice);
		UUID bid = placed(bob, 2400);
		// 2.6% of $24.00 is 62.4 cents, and 10 cents
		inbox(alice).andExpect(jsonPath("$.chargeBps").value(260)).andExpect(jsonPath("$.chargeFixedMinor").value(10));
		answer(alice, bid, card, 2400, 2400).andExpect(status().isConflict())
				.andExpect(content().string("What you would receive has changed. Check it and answer again."));
		answer(alice, bid, card, 2300, 2230).andExpect(status().isBadRequest());
		String body = text(answer(alice, bid, card, 2400, 2328).andExpect(status().isOk())
				.andExpect(jsonPath("$.chargeMinor").value(72)).andExpect(jsonPath("$.status").value("OFFERED")));
		assertThat(text(answer(alice, bid, card, 2400, 2328).andExpect(status().isOk()))).as("a repeat").isEqualTo(body);
		answer(alice, bid, card, 3000, 2912).andExpect(status().isConflict());
		inbox(alice).andExpect(jsonPath("$.bids").isEmpty()).andExpect(jsonPath("$.answers.length()").value(1));

		String seen = text(mine(bob).andExpect(jsonPath("$.items[0].answers.length()").value(1))
				.andExpect(jsonPath("$.items[0].answers[0].priceMinor").value(2400)));
		assertThat(seen).doesNotContain(card.toString(), alice.collectorId().toString(), "chargeMinor", "Mover");
		assertThat(text(inbox(alice))).doesNotContain(bob.collectorId().toString(), "Mover");

		UUID answer = answerId(bid);
		withdrawAnswer(bob, answer).andExpect(status().isNotFound());
		withdrawAnswer(alice, answer).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WITHDRAWN"));
		mine(bob).andExpect(jsonPath("$.items[0].answers").isEmpty());
		// and may ask another price instead
		answer(alice, bid, card, 3000, 2912).andExpect(status().isOk());
	}

	@Test
	void anAnswerCountsOnlyWhileItsCardCanBeSold() throws Exception {
		UUID card = openAndTakeCard(alice);
		UUID bid = placed(bob, 2400);
		answer(alice, bid, card, 2400, 2328).andExpect(status().isOk());
		jdbc.update("UPDATE adc SET asset_status = 'FROZEN' WHERE adc_id = ?", card);
		mine(bob).andExpect(jsonPath("$.items[0].answers").isEmpty());
		inbox(alice).andExpect(jsonPath("$.answers[0].available").value(false));
		jdbc.update("UPDATE adc SET asset_status = 'ACTIVE' WHERE adc_id = ?", card);
		mine(bob).andExpect(jsonPath("$.items[0].answers.length()").value(1));
		// as if it had been sold and bought back since
		jdbc.update("UPDATE ownership_record SET valid_from = now() WHERE adc_id = ? AND valid_to IS NULL", card);
		mine(bob).andExpect(jsonPath("$.items[0].answers").isEmpty());
	}

	@Test
	void aSealedForeignOrUnknownCardGetsTheSameAnswer() throws Exception {
		UUID bid = placed(bob, 2400);
		UUID sealed = jdbc.queryForObject("SELECT adc_id FROM pack_adc WHERE pack_id = ? AND position = 1", UUID.class,
				order.packId());
		String unknown = text(answer(alice, bid, UUID.randomUUID(), 2400, 2328).andExpect(status().isNotFound()));
		assertThat(text(answer(alice, bid, sealed, 2400, 2328).andExpect(status().isNotFound()))).isEqualTo(unknown);
		openAndTakeCard(alice);
		assertThat(text(answer(carol, bid, sealed, 2400, 2328).andExpect(status().isNotFound()))).isEqualTo(unknown);
		UUID other = jdbc.queryForObject("SELECT adc_id FROM pack_adc WHERE pack_id = ? AND position = 2", UUID.class,
				order.packId());
		assertThat(text(answer(alice, bid, other, 2400, 2328).andExpect(status().isNotFound())))
				.as("another card of theirs").isEqualTo(unknown);
		answer(bob, bid, sealed, 2400, 2328).andExpect(status().isNotFound());
	}

	@Test
	void placingIsRepeatableAndLimited() throws Exception {
		UUID template = templateInPack();
		String first = text(place(bob, template, 2400, "same").andExpect(status().isOk()));
		assertThat(text(place(bob, template, 2400, "same").andExpect(status().isOk()))).isEqualTo(first);
		place(bob, template, 2500, "same").andExpect(status().isConflict());
		place(bob, UUID.randomUUID(), 2400, "x").andExpect(status().isNotFound());
		place(bob, template, 99, "x").andExpect(status().isBadRequest());
		place(bob, template, 1_000_001, "x").andExpect(status().isBadRequest());
		for (int i = 0; i < 9; i++) {
			place(bob, template, 2400, "n" + i).andExpect(status().isOk());
		}
		place(bob, template, 2400, "eleventh").andExpect(status().isConflict())
				.andExpect(content().string("You already have 10 open bids. Withdraw one or wait."));
		UUID mine = UUID.fromString(first.split("\"")[3]);
		withdraw(carol, mine).andExpect(status().isNotFound());
		withdraw(bob, mine).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WITHDRAWN"));
		place(bob, template, 2400, "eleventh").andExpect(status().isOk());
	}

	@Test
	void buyersAndSellersPassTheAgeAndPlaceChecks() throws Exception {
		UUID card = openAndTakeCard(alice);
		UUID bid = placed(bob, 2400);
		jdbc.update("UPDATE collector SET birth_date = current_date - 6000 WHERE collector_id IN (?, ?)",
				alice.collectorId(), carol.collectorId());
		answer(alice, bid, card, 2400, 2328).andExpect(status().isForbidden())
				.andExpect(content().string("Only adults can buy and sell cards."));
		place(carol, templateInPack(), 2400, "k").andExpect(status().isForbidden());
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", bob.collectorId());
		place(bob, templateInPack(), 2400, "k").andExpect(status().isForbidden());
	}

	@Test
	void anEndedOrDismissedBidIsGone() throws Exception {
		UUID card = openAndTakeCard(alice);
		UUID bid = placed(bob, 2400);
		dismiss(carol, bid).andExpect(status().isNotFound());
		dismiss(alice, bid).andExpect(status().isNoContent());
		inbox(alice).andExpect(jsonPath("$.bids").isEmpty());

		answer(alice, bid, card, 2400, 2328).andExpect(status().isOk());
		jdbc.update("UPDATE bid SET expires_at = now() WHERE bid_id = ?", bid);
		mine(bob).andExpect(jsonPath("$.items[0].status").value("EXPIRED"))
				.andExpect(jsonPath("$.items[0].answers").isEmpty());
		assertThat(bids.expireDue(10)).isEqualTo(1);
		inbox(alice).andExpect(jsonPath("$.answers[0].status").value("CLOSED"));
		withdraw(bob, bid).andExpect(status().isConflict());
	}


	// ---- helpers ----

	/** Sends what is due, and lets the chain confirm it. */
	private void settle() {
		transfers.runOnce();
		sandbox().mine(3);
		transfers.runOnce();
	}

	private UUID openAndTakeCard(Collector holder) throws Exception {
		as(holder, post(ME + "/packs/" + order.packId() + "/open")).andExpect(status().isOk());
		return jdbc.queryForObject("SELECT adc_id FROM pack_adc WHERE pack_id = ? AND position = 1", UUID.class,
				order.packId());
	}

	private String codeOf(Collector collector) throws Exception {
		return text(as(collector, get(ME + "/code")).andExpect(status().isOk())).split("\"")[3];
	}

	/** The template of the pack's first card. */
	private UUID templateInPack() {
		return jdbc.queryForObject("SELECT a.template_id FROM pack_adc p JOIN adc a ON a.adc_id = p.adc_id "
				+ "WHERE p.pack_id = ? AND p.position = 1", UUID.class, order.packId());
	}

	private ResultActions place(Collector buyer, UUID template, long price, String key) throws Exception {
		return as(buyer, post(ME + "/bids").header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
				.content("{\"templateId\":\"" + template + "\",\"priceMinor\":" + price + ",\"openDays\":7}"));
	}

	private UUID placed(Collector buyer, long price) throws Exception {
		return UUID.fromString(text(place(buyer, templateInPack(), price, UUID.randomUUID().toString())
				.andExpect(status().isOk())).split("\"")[3]);
	}

	private ResultActions mine(Collector buyer) throws Exception {
		return as(buyer, get(ME + "/bids")).andExpect(status().isOk());
	}

	private String bidShape(Collector buyer) throws Exception {
		return text(mine(buyer));
	}

	private ResultActions inbox(Collector owner) throws Exception {
		return as(owner, get(ME + "/bid-inbox")).andExpect(status().isOk());
	}

	private ResultActions withdraw(Collector buyer, UUID bid) throws Exception {
		return as(buyer, post(ME + "/bids/" + bid + "/withdraw"));
	}

	private ResultActions dismiss(Collector owner, UUID bid) throws Exception {
		return as(owner, post(ME + "/bid-inbox/" + bid + "/dismiss"));
	}

	private ResultActions answer(Collector seller, UUID bid, UUID card, long price, long proceeds) throws Exception {
		return as(seller, post(ME + "/bid-inbox/" + bid + "/answers").contentType(MediaType.APPLICATION_JSON).content(
				"{\"adcId\":\"" + card + "\",\"priceMinor\":" + price + ",\"proceedsMinor\":" + proceeds + "}"));
	}

	private ResultActions withdrawAnswer(Collector seller, UUID answer) throws Exception {
		return as(seller, post(ME + "/bid-inbox/answers/" + answer + "/withdraw"));
	}

	private UUID answerId(UUID bid) {
		return jdbc.queryForObject("SELECT answer_id FROM bid_answer WHERE bid_id = ? AND status = 'OFFERED'", UUID.class,
				bid);
	}

	private static String text(ResultActions result) throws Exception {
		return result.andReturn().getResponse().getContentAsString();
	}

	private UUID holder(UUID card) {
		return jdbc.queryForObject("SELECT collector_id FROM ownership_record WHERE adc_id = ? AND valid_to IS NULL",
				UUID.class, card);
	}

	private String chainStatus(UUID card) {
		return jdbc.queryForObject("SELECT chain_status FROM card_transfer WHERE adc_id = ?", String.class, card);
	}

	private String token(UUID card, String column) {
		return jdbc.queryForObject("SELECT " + column + " FROM blockchain_token WHERE adc_id = ?", String.class, card);
	}

	private int requests() {
		return jdbc.queryForObject("SELECT count(*) FROM blockchain_transfer", Integer.class);
	}

	private SandboxChainProvider sandbox() {
		return (SandboxChainProvider) chain;
	}

	private boolean minted() {
		return jdbc.queryForObject("""
				SELECT bool_and(a.issuance_status = 'ISSUED') FROM pack_adc pa JOIN adc a ON a.adc_id = pa.adc_id
				WHERE pa.pack_id = ?
				""", Boolean.class, order.packId());
	}

	private interface Call {
		ResultActions perform() throws Exception;
	}

	private List<Integer> together(Call... calls) throws Exception {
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

	private ResultActions as(Collector collector,
			MockHttpServletRequestBuilder request) throws Exception {
		return mockMvc.perform(request.header("Authorization", "Bearer " + collector.token()));
	}

	private Collector registerCollector() throws Exception {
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
