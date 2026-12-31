package com.example.collectb.cardtransfer;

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
import com.example.collectb.adc.service.CardGiftService;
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

/**
 * TR-06 and TR-04: a card from an opened pack is offered to another collector's code, moves when they accept, and its
 * token follows on the sandbox chain. The chain moves only when a test mines, and the jobs are stepped by hand.
 */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.commerce.purchase.recovery-enabled=false", "collectb.commerce.reconciliation.enabled=false",
		"collectb.pack-mint.enabled=true", "collectb.pack-mint.interval=PT24H", "collectb.pack-transfer.enabled=true",
		"collectb.pack-transfer.interval=PT24H", "collectb.card-transfer.enabled=true", "collectb.card-gift.expiry-interval=PT24H",
		"collectb.card-transfer.interval=PT24H", "collectb.card-transfer.offers-per-minute=15",
		"collectb.blockchain.reconciliation.enabled=false", "collectb.blockchain.sandbox.block-time=PT0S" })
@ExtendWith(OutputCaptureExtension.class)
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class CardGiftIT {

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
	private CardGiftService gifts;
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
	void anAcceptedCardChangesHandsAndItsTokenFollows() throws Exception {
		UUID card = openAndTakeCard(alice);
		String offered = offer(alice, card, codeOf(bob), "k1").andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("OFFERED")).andReturn().getResponse().getContentAsString();
		assertThat(offered).doesNotContain(bob.collectorId().toString());
		assertThat(holder(card)).as("nothing moves before the answer").isEqualTo(alice.collectorId());
		as(alice, get(ME + "/adcs")).andExpect(jsonPath("$.items[?(@.adcId=='" + card + "')].reserved").value(true));

		String inbox = as(bob, get(ME + "/gifts")).andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].direction").value("INCOMING")).andReturn().getResponse().getContentAsString();
		assertThat(inbox).doesNotContain(alice.collectorId().toString(), card.toString(), "Mover");

		answer(bob, giftId(card), "accept").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
		answer(bob, giftId(card), "accept").andExpect(status().isOk());
		assertThat(holder(card)).isEqualTo(bob.collectorId());
		as(bob, get(ME + "/adcs")).andExpect(jsonPath("$.totalItems").value(1))
				.andExpect(jsonPath("$.items[0].acquisitionType").value("TRANSFER"))
				.andExpect(jsonPath("$.items[0].transferConfirming").value(true));
		offer(bob, card, codeOf(carol), "k1").andExpect(status().isConflict());

		settle();
		assertThat(chainStatus(card)).isEqualTo("CONFIRMED");
		assertThat(token(card, "token_status")).isEqualTo("TRANSFERRED");
		assertThat(jdbc.queryForList("SELECT DISTINCT t.owner_wallet_address FROM blockchain_token t JOIN pack_adc pa "
				+ "ON pa.adc_id = t.adc_id WHERE pa.pack_id = ?", String.class, order.packId()))
				.as("only the sent card left the sender's wallet").hasSize(2);
		as(bob, get(ME + "/adcs")).andExpect(jsonPath("$.items[0].transferConfirming").value(false));
		reconciler.run("tr04-test", 500, Duration.ofHours(1), Duration.ofHours(1));
		assertThat(token(card, "mismatch_code")).isNull();

		offer(bob, card, codeOf(carol), "k1").andExpect(status().isOk());
		assertThat(jdbc.queryForList("""
				SELECT DISTINCT jsonb_object_keys(payload) FROM outbox_event
				WHERE event_type IN ('card.gift-offered', 'card.transferred')
				""", String.class)).containsExactlyInAnyOrder("giftId", "adcId", "transferId");
	}

	@Test
	void anOfferThatIsDeclinedCancelledOrTooOldFreesTheCard() throws Exception {
		UUID card = openAndTakeCard(alice);
		offer(alice, card, codeOf(bob), "k1").andExpect(status().isOk());
		offer(alice, card, codeOf(carol), "k2").andExpect(status().isConflict())
				.andExpect(content().string("This card is already offered to someone."));
		answer(bob, giftId(card), "decline").andExpect(status().isOk());
		answer(bob, giftId(card), "accept").andExpect(status().isConflict());

		offer(alice, card, codeOf(bob), "k3").andExpect(status().isOk());
		answer(alice, giftId(card), "cancel").andExpect(status().isOk());
		answer(bob, giftId(card), "accept").andExpect(status().isConflict());

		offer(alice, card, codeOf(bob), "k4").andExpect(status().isOk());
		jdbc.update("UPDATE card_gift SET created_at = now() - interval '8 days', expires_at = now() - interval '1 second' WHERE gift_id = ?",
				giftId(card));
		// also before the job has closed it
		answer(bob, giftId(card), "accept").andExpect(status().isConflict());
		as(bob, get(ME + "/gifts")).andExpect(jsonPath("$.items[?(@.status=='OFFERED')]").isEmpty());
		assertThat(gifts.expireDue(100)).isOne();
		assertThat(gifts.expireDue(100)).isZero();
		assertThat(holder(card)).isEqualTo(alice.collectorId());
		offer(alice, card, codeOf(carol), "k5").andExpect(status().isOk());
	}

	@Test
	void onlyTheRecipientAnswersAndOnlyTheSenderCancels() throws Exception {
		UUID card = openAndTakeCard(alice);
		offer(alice, card, codeOf(bob), "k1").andExpect(status().isOk());

		for (Collector stranger : List.of(alice, carol)) {
			answer(stranger, giftId(card), "accept").andExpect(status().isNotFound());
			answer(stranger, giftId(card), "decline").andExpect(status().isNotFound());
		}
		answer(bob, giftId(card), "cancel").andExpect(status().isNotFound());
		answer(bob, UUID.randomUUID(), "accept").andExpect(status().isNotFound());
		as(carol, get(ME + "/gifts")).andExpect(jsonPath("$.items").isEmpty());
		mockMvc.perform(get(ME + "/gifts")).andExpect(r -> assertThat(r.getResponse().getStatus()).isIn(302, 401));
		assertThat(holder(card)).isEqualTo(alice.collectorId());
	}

	@Test
	void anUnknownAndAnIneligibleCodeGetTheSameAnswerAndOnlyForACardOneCanSend() throws Exception {
		String bobs = codeOf(bob);
		UUID sealed = jdbc.queryForObject("SELECT adc_id FROM pack_adc WHERE pack_id = ? AND position = 1", UUID.class,
				order.packId());
		String notFound = text(offer(alice, sealed, bobs, "s1").andExpect(status().isNotFound()));
		assertThat(text(offer(carol, sealed, bobs, "s2").andExpect(status().isNotFound()))).isEqualTo(notFound);
		assertThat(text(offer(alice, UUID.randomUUID(), bobs, "s3").andExpect(status().isNotFound()))).isEqualTo(notFound);

		UUID card = openAndTakeCard(alice);
		assertThat(text(offer(carol, card, "ABCDEFGHJKMN", "s4").andExpect(status().isNotFound()))).isEqualTo(notFound);
		String unknown = text(offer(alice, card, "ABCDEFGHJKMN", "u1").andExpect(status().isUnprocessableContent()));
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", bob.collectorId());
		assertThat(text(offer(alice, card, bobs, "u2").andExpect(status().isUnprocessableContent()))).isEqualTo(unknown);
		offer(alice, card, codeOf(alice), "u3").andExpect(status().isUnprocessableContent());
		jdbc.update("UPDATE collector SET account_status = 'ACTIVE' WHERE collector_id = ?", bob.collectorId());
		as(bob, post(ME + "/code/renew")).andExpect(status().isOk());
		assertThat(text(offer(alice, card, bobs, "u4").andExpect(status().isUnprocessableContent())))
				.as("a replaced code names nobody").isEqualTo(unknown);

		assertThat(jdbc.queryForObject("SELECT count(*) FROM card_reservation WHERE adc_id = ?", Integer.class, card))
				.as("a refused offer reserves nothing").isZero();
		offer(alice, card, codeOf(bob).toLowerCase().replace('-', ' '), "u1").andExpect(status().isOk());
	}

	@Test
	void theSameKeyReturnsTheSameOfferAndNothingElse() throws Exception {
		UUID card = openAndTakeCard(alice);
		offer(alice, card, codeOf(bob), "k1").andExpect(status().isOk());
		answer(bob, giftId(card), "accept").andExpect(status().isOk());

		offer(alice, card, codeOf(bob), "k1").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
		offer(alice, card, codeOf(carol), "k1").andExpect(status().isConflict());
		offer(alice, card, codeOf(bob), " ").andExpect(status().isBadRequest());
		offer(alice, card, codeOf(bob), "k".repeat(101)).andExpect(status().isBadRequest());
		offer(alice, card, " ", "k2").andExpect(status().isBadRequest());
	}

	@Test
	void aCardThatCannotMoveAnyMoreIsNotHandedOver() throws Exception {
		UUID card = openAndTakeCard(alice);
		offer(alice, card, codeOf(bob), "k1").andExpect(status().isOk());

		jdbc.update("UPDATE adc SET asset_status = 'FROZEN' WHERE adc_id = ?", card);
		String refused = text(answer(bob, giftId(card), "accept").andExpect(status().isConflict()));
		jdbc.update("UPDATE adc SET asset_status = 'ACTIVE' WHERE adc_id = ?", card);
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", alice.collectorId());
		assertThat(text(answer(bob, giftId(card), "accept").andExpect(status().isConflict())))
				.as("the recipient is not told why").isEqualTo(refused);
		jdbc.update("UPDATE collector SET account_status = 'ACTIVE' WHERE collector_id = ?", alice.collectorId());
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", bob.collectorId());
		answer(bob, giftId(card), "accept").andExpect(status().isForbidden());
		jdbc.update("UPDATE collector SET account_status = 'ACTIVE' WHERE collector_id = ?", bob.collectorId());

		UUID attemptId = jdbc.queryForObject("""
				SELECT a.attempt_id FROM payment_attempt a JOIN purchase_order o ON o.transaction_id = a.transaction_id
				WHERE o.order_id = ?
				""", UUID.class, order.orderId());
		purchases.onProviderEvent(payments.forge("refund", attemptId, PaymentEventType.REFUNDED, 499, "USD"));
		assertThat(text(answer(bob, giftId(card), "accept").andExpect(status().isConflict()))).isEqualTo(refused);
		assertThat(holder(card)).isEqualTo(alice.collectorId());
		answer(alice, giftId(card), "cancel").andExpect(status().isOk());
		offer(alice, card, codeOf(bob), "k2").andExpect(status().isConflict());
	}

	@Test
	void aCardWaitsForTheTransferOfThePackItCameIn() throws Exception {
		as(alice, post(ME + "/packs/" + order.packId() + "/transfer").header("Idempotency-Key", "p1")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"recipientCollectorId\":\"" + bob.collectorId() + "\"}")).andExpect(status().isOk());
		UUID card = openAndTakeCard(bob);

		offer(bob, card, codeOf(carol), "k1").andExpect(status().isConflict())
				.andExpect(content().string("This card is still being confirmed. You can send it once that is done."));
		as(bob, get(ME + "/adcs")).andExpect(jsonPath("$.items[0].transferConfirming").value(true));

		packTransfers.runOnce();
		sandbox().mine(3);
		packTransfers.runOnce();
		offer(bob, card, codeOf(carol), "k1").andExpect(status().isOk());
	}

	@Test
	void openOffersAndAttemptsAreLimited() throws Exception {
		UUID card = openAndTakeCard(alice);
		offer(alice, card, codeOf(bob), "k0").andExpect(status().isOk());
		answer(bob, giftId(card), "decline").andExpect(status().isOk());
		for (int i = 0; i < 10; i++) {
			jdbc.update("""
					INSERT INTO card_gift (gift_id, adc_id, from_collector_id, to_collector_id, recipient_code,
						idempotency_key, created_at, expires_at)
					SELECT gen_random_uuid(), adc_id, from_collector_id, to_collector_id, recipient_code, ?, now(),
						now() + interval '7 days' FROM card_gift WHERE idempotency_key = 'k0' AND adc_id = ?
					""", "open-" + i, card);
		}
		offer(alice, card, codeOf(bob), "k1").andExpect(status().isConflict())
				.andExpect(content().string("You already have 10 offers waiting for an answer. Cancel one or wait."));
		jdbc.update("UPDATE card_gift SET status = 'CANCELLED', ended_at = now() WHERE idempotency_key LIKE 'open-%' AND adc_id = ?", card);
		for (int i = 0; i < 19; i++) {
			jdbc.update("""
					INSERT INTO card_gift (gift_id, adc_id, from_collector_id, to_collector_id, recipient_code,
						idempotency_key, status, created_at, expires_at, ended_at)
					SELECT gen_random_uuid(), adc_id, from_collector_id, to_collector_id, recipient_code, ?, 'CANCELLED', now(),
						now() + interval '7 days', now() FROM card_gift WHERE idempotency_key = 'k0' AND adc_id = ?
					""", "today-" + i, card);
		}
		offer(alice, card, codeOf(bob), "k2").andExpect(status().isConflict())
				.andExpect(content().string("You can offer 30 cards in 24 hours. Try again later."));
		for (int i = 0; i < 12; i++) {
			offer(alice, card, codeOf(bob), "k0");
		}
		offer(alice, card, codeOf(bob), "k0").andExpect(status().isTooManyRequests());
	}

	@Test
	void answersThatArriveTogetherDoOneThing() throws Exception {
		UUID card = openAndTakeCard(alice);
		String bobs = codeOf(bob);
		String carols = codeOf(carol);
		assertThat(together(() -> offer(alice, card, bobs, "a"), () -> offer(alice, card, carols, "b")))
				.containsExactlyInAnyOrder(200, 409);
		Collector recipient = jdbc.queryForObject("SELECT to_collector_id FROM card_gift WHERE adc_id = ?", UUID.class, card)
				.equals(bob.collectorId()) ? bob : carol;
		UUID gift = giftId(card);

		assertThat(together(() -> answer(recipient, gift, "accept"), () -> answer(alice, gift, "cancel")))
				.containsExactlyInAnyOrder(200, 409);

		boolean accepted = jdbc.queryForObject("SELECT status = 'ACCEPTED' FROM card_gift WHERE gift_id = ?", Boolean.class, gift);
		assertThat(holder(card)).isEqualTo(accepted ? recipient.collectorId() : alice.collectorId());
		assertThat(jdbc.queryForObject("SELECT count(*) FROM card_transfer WHERE adc_id = ?", Integer.class, card))
				.isEqualTo(accepted ? 1 : 0);
	}

	@Test
	void repeatedAcceptsMoveTheCardOnce() throws Exception {
		UUID card = openAndTakeCard(alice);
		offer(alice, card, codeOf(bob), "k1").andExpect(status().isOk());
		UUID gift = giftId(card);

		assertThat(together(() -> answer(bob, gift, "accept"), () -> answer(bob, gift, "accept"),
				() -> answer(bob, gift, "accept"))).containsOnly(200);

		assertThat(jdbc.queryForObject("SELECT count(*) FROM card_transfer WHERE adc_id = ?", Integer.class, card)).isOne();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM ownership_record WHERE adc_id = ?", Integer.class, card))
				.isEqualTo(2);
	}

	@Test
	void aFailedChainTransferIsRetriedUnderANewKeyAndNeverMovesTheLedgerBack() throws Exception {
		UUID card = sentToBob();
		scenario.failOnChainNext(1);
		settle();
		assertThat(chainStatus(card)).isEqualTo("FAILED");
		assertThat(holder(card)).isEqualTo(bob.collectorId());
		transfers.runOnce();
		assertThat(requests()).as("nothing happens before the retry is due").isOne();

		jdbc.update("UPDATE card_transfer SET chain_next_at = now() - interval '1 second' WHERE adc_id = ?", card);
		settle();
		assertThat(chainStatus(card)).isEqualTo("CONFIRMED");
		assertThat(requests()).isEqualTo(2);
	}

	@Test
	void aLostAnswerAndACrashSendNothingTwice() throws Exception {
		UUID card = sentToBob();
		scenario.failAfterSubmitNext(1);
		transfers.runOnce();
		assertThat(chainStatus(card)).as("the outcome is unknown").isEqualTo("PENDING");
		transfers.runOnce();
		jdbc.update("UPDATE card_transfer SET chain_status = 'PENDING', chain_sent_at = NULL WHERE adc_id = ?", card);
		settle();

		assertThat(chainStatus(card)).isEqualTo("CONFIRMED");
		assertThat(requests()).isOne();
	}

	@Test
	void theChainWaitsForAFrozenCardAndASuspendedRecipientAndAlertsOnce(CapturedOutput output) throws Exception {
		UUID card = sentToBob();
		jdbc.update("UPDATE adc SET asset_status = 'FROZEN' WHERE adc_id = ?", card);
		transfers.runOnce();
		jdbc.update("UPDATE adc SET asset_status = 'ACTIVE' WHERE adc_id = ?", card);
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", bob.collectorId());
		transfers.runOnce();
		assertThat(requests()).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM custody_account WHERE collector_id = ?", Integer.class,
				bob.collectorId())).as("no wallet for someone who may not receive").isZero();

		String id = jdbc.queryForObject("SELECT transfer_id::text FROM card_transfer WHERE adc_id = ?", String.class, card);
		PackRecordForger.run(jdbc, "UPDATE card_transfer SET created_at = now() - interval '2 hours' WHERE adc_id = '" + card + "'");
		transfers.runOnce();
		transfers.runOnce();
		assertThat(output.getAll().split("card_transfer_stuck transfer_id=" + id, -1)).hasSize(2);

		jdbc.update("UPDATE collector SET account_status = 'ACTIVE' WHERE collector_id = ?", bob.collectorId());
		settle();
		assertThat(chainStatus(card)).isEqualTo("CONFIRMED");
	}

	// ---- helpers ----

	private UUID sentToBob() throws Exception {
		UUID card = openAndTakeCard(alice);
		offer(alice, card, codeOf(bob), "k1").andExpect(status().isOk());
		answer(bob, giftId(card), "accept").andExpect(status().isOk());
		return card;
	}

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

	private ResultActions offer(Collector sender, UUID card, String code, String key) throws Exception {
		return as(sender, post(ME + "/adcs/" + card + "/gift").header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON).content("{\"recipientCode\":\"" + code + "\"}"));
	}

	private ResultActions answer(Collector collector, UUID gift, String action) throws Exception {
		return as(collector, post(ME + "/gifts/" + gift + "/" + action));
	}

	private static String text(ResultActions result) throws Exception {
		return result.andReturn().getResponse().getContentAsString();
	}

	/** The latest offer of the card. */
	private UUID giftId(UUID card) {
		return jdbc.queryForObject("SELECT gift_id FROM card_gift WHERE adc_id = ? ORDER BY (status = 'OFFERED') DESC, "
				+ "created_at DESC LIMIT 1", UUID.class, card);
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
