package com.example.collectb.vault;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.example.collectb.adc.service.PackMintService;
import com.example.collectb.adc.service.PackMintService.MintCard;
import com.example.collectb.blockchain.model.MintBatch;
import com.example.collectb.blockchain.model.MintItem;
import com.example.collectb.blockchain.model.ProofHash;
import com.example.collectb.blockchain.model.WalletAddress;
import com.example.collectb.blockchain.provider.ChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainScenario;
import com.example.collectb.blockchain.service.BlockchainPort;
import com.example.collectb.blockchain.service.MintInFlightException;
import com.example.collectb.blockchain.service.MintKeyFencedException;
import com.example.collectb.custody.service.CustodyPort;
import com.example.collectb.packmint.PackMintOrchestrator;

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
		"collectb.commerce.purchase.recovery-enabled=false", "collectb.commerce.reconciliation.enabled=false", "collectb.pack-mint.enabled=true", "collectb.pack-mint.interval=PT24H",
		"collectb.blockchain.reconciliation.enabled=false", "collectb.blockchain.sandbox.block-time=PT0S", "collectb.pack-transfer.enabled=false",
		"collectb.pack-burn.enabled=false" })
@ExtendWith(OutputCaptureExtension.class)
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
	@Autowired
	private PackMintService mints;
	@Autowired
	private PackMintOrchestrator orchestrator;
	@Autowired
	private com.example.collectb.blockchain.service.BlockchainReconciler reconciler;
	@Autowired
	private CustodyPort custody;
	@Autowired
	private com.example.collectb.collector.service.CollectorEligibilityPolicy eligibility;
	@Autowired
	private BlockchainPort blockchain;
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
						{"email": "padmin@example.com", "password": "abc123"}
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
		PackRecordForger.run(jdbc, "DELETE FROM pack_mint_operator_action WHERE pack_id IN " + packs);
		jdbc.update("DELETE FROM pack_mint_item WHERE pack_id IN " + packs);
		jdbc.update("DELETE FROM pack_mint WHERE pack_id IN " + packs);
		jdbc.update("DELETE FROM blockchain_token WHERE adc_id IN " + adcs);
		jdbc.update("DELETE FROM blockchain_mint_request r WHERE r.request_key LIKE 'pack-mint:%' AND NOT EXISTS "
				+ "(SELECT 1 FROM blockchain_token t WHERE t.request_key = r.request_key)");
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
				""", order.packId())).containsEntry("reason", "test reason").containsEntry("email", "padmin@example.com");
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
	void theConfirmedSerialsOfAMintedPackAreRetired() throws Exception {
		scenario.reset();
		mints.request(order.packId());
		for (int i = 0; i < 12; i++) {
			orchestrator.runOnce();
			((SandboxChainProvider) chain).mine(1);
		}
		assertThat(serials()).containsOnly("CONFIRMED");

		refund(admin).andExpect(status().isOk());

		assertThat(serials()).containsOnly("RETIRED");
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
		mint("CONFIRMED", "ISSUED");
		transfer(alice, bob).andExpect(status().isOk());
		refund(admin).andExpect(status().isConflict());

		jdbc.update("UPDATE pack_transfer SET chain_status = 'CONFIRMED' WHERE pack_id = ?", order.packId());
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
						{"email": "buser2@example.com", "password": "abc123"}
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
		mint("CONFIRMED", "ISSUED");
		List<Integer> results = together(() -> refund(admin), () -> transfer(alice, bob));

		assertThat(results.stream().filter(code -> code == 200)).hasSize(1);
		assertThat(results).allMatch(code -> code == 200 || code == 404 || code == 409);
		assertThat(refunds()).isEqualTo("VOIDED".equals(packStatus()) ? 1 : 0);
	}

	// ---- pack mints that cannot finish (PK-34d) ----

	@Test
	void aMintThatDoesNotMoveIsFlaggedAndAlertsOnce(CapturedOutput output) {
		mints.request(order.packId());
		PackMintOrchestrator noWallet = new PackMintOrchestrator(mints, Mockito.mock(CustodyPort.class), blockchain, eligibility,
				Duration.ofHours(1));
		noWallet.runOnce();
		assertThat(stuckReason()).as("a fresh attempt is not stuck").isNull();

		ageAttempts();
		noWallet.runOnce();
		noWallet.runOnce();

		assertThat(stuckReason()).isEqualTo("NO_PROGRESS");
		assertThat(output.getAll().split("pack_mint_stuck pack_id=" + order.packId(), -1)).hasSize(2);
	}

	@Test
	void anAttemptThatMovesAgainIsNoLongerStuck() {
		mints.request(order.packId());
		mints.prepare(order.packId(), 1);
		stick();

		mints.submitted(order.packId(), 1);

		assertThat(stuckReason()).isNull();
	}

	@Test
	void aLastFailedAttemptIsFlaggedAndCanBeRetried() throws Exception {
		mint("FAILED", "PENDING_ISSUANCE");
		for (int attempt = 1; attempt <= PackMintService.MAX_ATTEMPTS; attempt++) {
			jdbc.update("INSERT INTO pack_mint (pack_id, attempt, idempotency_key, mint_status) VALUES (?, ?, ?, 'FAILED')",
					order.packId(), attempt, "pack-mint:" + order.packId() + (attempt == 1 ? "" : ":" + attempt));
		}

		mints.markStuck(Duration.ofHours(1));

		assertThat(jdbc.queryForList("SELECT attempt FROM pack_mint WHERE pack_id = ? AND stuck_reason = 'ATTEMPTS_EXHAUSTED'",
				Integer.class, order.packId())).containsExactly(PackMintService.MAX_ATTEMPTS);
		operate("retry", 3, admin).andExpect(status().isOk()).andExpect(jsonPath("$.attempt").value(4));
		assertThat(attemptStatus(4)).isEqualTo("PENDING");
	}

	@Test
	void aReleasedMintCanBeRefunded() throws Exception {
		mints.request(order.packId());
		mints.prepare(order.packId(), 1);
		refund(admin).andExpect(status().isConflict());
		operate("release", 1, admin).andExpect(status().isConflict());
		stick();

		operate("release", 1, admin).andExpect(status().isOk());

		assertThat(attemptStatus(1)).isEqualTo("RELEASED");
		assertThat(cards("mint_status")).containsOnly("FAILED");
		assertThat(jdbc.queryForMap("""
				SELECT a.action, a.reason, u.email FROM pack_mint_operator_action a
				JOIN platform_user u ON u.user_id = a.user_id WHERE a.pack_id = ?
				""", order.packId())).containsEntry("action", "RELEASE_REQUESTED").containsEntry("reason", "test reason")
				.containsEntry("email", "padmin@example.com");
		operate("release", 1, admin).andExpect(status().isOk());
		assertThat(operatorActions()).as("a repeat records nothing new").isOne();
		refund(admin).andExpect(status().isOk());
		assertThat(packStatus()).isEqualTo("VOIDED");
		assertThat(serials()).containsOnly("RETIRED");
		assertThat(jdbc.queryForList("""
				SELECT p.authenticity_status || ' ' || p.current_version FROM digital_passport p
				JOIN pack_adc c ON c.adc_id = p.adc_id WHERE c.pack_id = ?
				""", String.class, order.packId())).hasSize(CARDS).containsOnly("REVOKED 2");
	}

	@Test
	void aSubmitThatArrivesAfterTheReleaseMintsNothing() throws Exception {
		mints.request(order.packId());
		List<MintCard> prepared = mints.prepare(order.packId(), 1);
		stick();
		operate("release", 1, admin).andExpect(status().isOk());

		assertThatThrownBy(() -> blockchain.submitMintBatch(batch(prepared), key(1)))
				.isInstanceOf(MintKeyFencedException.class);

		assertThat(tokens()).isZero();
	}

	@Test
	void aBatchThatWasRegisteredCannotBeReleased() throws Exception {
		scenario.reset();
		mints.request(order.packId());
		List<MintCard> prepared = mints.prepare(order.packId(), 1);
		// it got through, but the caller never heard: the attempt is still SUBMITTING
		blockchain.submitMintBatch(batch(prepared), key(1));
		stick();

		operate("release", 1, admin).andExpect(status().isConflict());

		assertThat(attemptStatus(1)).isEqualTo("SUBMITTING");
		assertThat(cards("mint_status")).containsOnly("SUBMITTED");
		assertThat(operatorActions()).as("the request is on record, though it was refused").isOne();
		refund(admin).andExpect(status().isConflict());
	}

	@Test
	void aLiveMintUnderAnotherKeyBlocksTheRelease() throws Exception {
		scenario.reset();
		mints.request(order.packId());
		List<MintCard> prepared = mints.prepare(order.packId(), 1);
		blockchain.submitMintBatch(batch(prepared), "pack-mint:" + order.packId() + ":other");
		stick();

		operate("release", 1, admin).andExpect(status().isConflict());

		assertThat(blockchain.isMintKeyFenced(key(1))).isFalse();
		assertThat(cards("mint_status")).containsOnly("SUBMITTED");
		refund(admin).andExpect(status().isConflict());
	}

	@Test
	void aFenceTheJobPlacedItselfEndsAsAFailedAttemptThatIsRetried() {
		mints.request(order.packId());
		List<MintCard> prepared = mints.prepare(order.packId(), 1);
		assertThat(blockchain.fenceMintKey(key(1), prepared.stream().map(MintCard::adcId).toList())).isTrue();

		orchestrator.runOnce();

		assertThat(attemptStatus(1)).isEqualTo("FAILED");
		assertThat(attemptStatus(2)).isEqualTo("PENDING");
	}

	@Test
	void aReleaseThatStoppedAfterTheFenceIsFinishedByTheNextRun() {
		mints.request(order.packId());
		mints.prepare(order.packId(), 1);
		stick();
		PackMintService.Releasable asked = mints.requestRelease(order.packId(), 1, adminId(), "test reason");
		assertThat(blockchain.fenceMintKey(asked.key(), asked.cards())).isTrue();

		// even with no wallet to be had, which may be why it was released
		new PackMintOrchestrator(mints, Mockito.mock(CustodyPort.class), blockchain, eligibility, Duration.ofHours(1)).runOnce();

		assertThat(attemptStatus(1)).isEqualTo("RELEASED");
		assertThat(cards("mint_status")).containsOnly("FAILED");
		assertThat(tokens()).isZero();
	}

	@Test
	void aMintInFlightUnderAnotherKeyFailsNothing() {
		mints.request(order.packId());
		mints.prepare(order.packId(), 1);
		BlockchainPort inFlight = Mockito.mock(BlockchainPort.class);
		Mockito.when(inFlight.submitMintBatch(Mockito.any(), Mockito.anyString()))
				.thenThrow(new MintInFlightException(List.of(UUID.randomUUID())));

		new PackMintOrchestrator(mints, custody, inFlight, eligibility, Duration.ofHours(1)).runOnce();

		assertThat(attemptStatus(1)).isEqualTo("SUBMITTING");
		assertThat(cards("mint_status")).containsOnly("SUBMITTED");
		Mockito.verify(inFlight, Mockito.never()).fenceMintKey(Mockito.anyString(), Mockito.any());
	}

	@Test
	void retryingAnOpenAttemptKeepsItsKey() throws Exception {
		mints.request(order.packId());
		operate("retry", 1, admin).andExpect(status().isConflict());
		stick();

		operate("retry", 1, admin).andExpect(status().isOk()).andExpect(jsonPath("$.attempt").value(1));

		assertThat(stuckReason()).isNull();
		assertThat(jdbc.queryForList("SELECT idempotency_key FROM pack_mint WHERE pack_id = ?", String.class,
				order.packId())).containsExactly(key(1));
	}

	@Test
	void retryingAfterAReleaseMintsUnderANewKey() throws Exception {
		scenario.reset();
		mints.request(order.packId());
		stick();
		operate("release", 1, admin).andExpect(status().isOk());

		operate("retry", 1, admin).andExpect(status().isOk()).andExpect(jsonPath("$.attempt").value(2));
		operate("retry", 1, admin).andExpect(status().isConflict());
		for (int i = 0; i < 12; i++) {
			orchestrator.runOnce();
			((SandboxChainProvider) chain).mine(1);
		}

		assertThat(attemptStatus(2)).isEqualTo("CONFIRMED");
		assertThat(cards("issuance_status")).containsOnly("ISSUED");
		assertThat(jdbc.queryForList("SELECT DISTINCT request_key FROM blockchain_token WHERE adc_id IN "
				+ "(SELECT adc_id FROM pack_adc WHERE pack_id = ?)", String.class, order.packId())).containsExactly(key(2));
		open().andExpect(status().isOk());
	}

	@Test
	void onlyAPlatformAdministratorOperatesAMint() throws Exception {
		mints.request(order.packId());
		stick();

		operate("release", 1, alice.token()).andExpect(status().isForbidden());
		operate("retry", 1, alice.token()).andExpect(status().isForbidden());
		operate("retry", 9, admin).andExpect(status().isNotFound());

		assertThat(attemptStatus(1)).isEqualTo("PENDING");
		assertThat(operatorActions()).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_mint_request WHERE request_key = ?",
				Integer.class, key(1))).as("nothing was fenced").isZero();
	}

	// ---- a buyer who may not receive cards any more (PK-34e) ----

	@Test
	void aSuspendedBuyerGetsNoWalletAndNoMintAndThePackCanBeRefunded() throws Exception {
		assertNoWalletAndNoMintThenRefundable("account_status", "SUSPENDED");
	}

	@Test
	void aClosedBuyerGetsNoWalletAndNoMintAndThePackCanBeRefunded() throws Exception {
		assertNoWalletAndNoMintThenRefundable("account_status", "CLOSED");
	}

	@Test
	void anIneligibleBuyerGetsNoWalletAndNoMintAndThePackCanBeRefunded() throws Exception {
		assertNoWalletAndNoMintThenRefundable("eligibility_status", "INELIGIBLE");
	}

	private void assertNoWalletAndNoMintThenRefundable(String column, String value) throws Exception {
		scenario.reset();
		mints.request(order.packId());
		jdbc.update("UPDATE collector SET " + column + " = ? WHERE collector_id = ?", value, alice.collectorId());

		orchestrator.runOnce();
		orchestrator.runOnce();

		assertThat(wallets()).isZero();
		assertThat(tokens()).isZero();
		assertThat(attemptStatus(1)).isEqualTo("PENDING");
		stick();
		refund(admin).andExpect(status().isOk());
		assertThat(packStatus()).isEqualTo("VOIDED");
	}

	@Test
	void aReinstatedBuyersPackIsMinted() throws Exception {
		scenario.reset();
		mints.request(order.packId());
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", alice.collectorId());
		orchestrator.runOnce();
		assertThat(attemptStatus(1)).isEqualTo("PENDING");

		jdbc.update("UPDATE collector SET account_status = 'ACTIVE' WHERE collector_id = ?", alice.collectorId());
		for (int i = 0; i < 12; i++) {
			orchestrator.runOnce();
			((SandboxChainProvider) chain).mine(1);
		}

		assertThat(attemptStatus(1)).isEqualTo("CONFIRMED");
		assertThat(cards("issuance_status")).containsOnly("ISSUED");
	}

	@Test
	void aBuyerSuspendedAfterTheCardsWerePreparedIsNotSentToTheChain() throws Exception {
		scenario.reset();
		mints.request(order.packId());
		mints.prepare(order.packId(), 1);
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", alice.collectorId());

		orchestrator.runOnce();

		assertThat(wallets()).isZero();
		assertThat(tokens()).isZero();
		assertThat(attemptStatus(1)).isEqualTo("SUBMITTING");
		refund(admin).andExpect(status().isConflict());
		stick();
		operate("release", 1, admin).andExpect(status().isOk());
		refund(admin).andExpect(status().isOk());
		assertThat(packStatus()).isEqualTo("VOIDED");
	}

	@Test
	void theReconcilerDoesNotResendABatchForABuyerSuspendedSinceItWasStored() {
		scenario.reset();
		mints.request(order.packId());
		scenario.failNext(1);
		orchestrator.runOnce();
		assertThat(tokens()).as("stored, and the send failed").isEqualTo(CARDS);
		UUID card = jdbc.queryForObject("SELECT adc_id FROM pack_adc WHERE pack_id = ? AND position = 1", UUID.class,
				order.packId());
		assertThat(chain.findMint(key(1), card)).isEmpty();
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", alice.collectorId());

		reconcile();
		assertThat(chain.findMint(key(1), card)).isEmpty();
		assertThat(cards("mint_status")).containsOnly("SUBMITTED");

		jdbc.update("UPDATE collector SET account_status = 'ACTIVE' WHERE collector_id = ?", alice.collectorId());
		reconcile();
		assertThat(chain.findMint(key(1), card)).as("sent once the buyer is reinstated").isPresent();
	}

	private void reconcile() {
		jdbc.update("UPDATE blockchain_token SET updated_at = now() - interval '1 hour', created_at = now() - interval "
				+ "'2 hours', last_reconciled_at = NULL WHERE adc_id IN (SELECT adc_id FROM pack_adc WHERE pack_id = ?)",
				order.packId());
		try {
			reconciler.run("pk-34e-test", 500, Duration.ofMinutes(1), Duration.ofDays(1));
		}
		finally {
			jdbc.update("DELETE FROM blockchain_cursor WHERE consumer = 'pk-34e-test'");
		}
	}

	private int wallets() {
		return jdbc.queryForObject("SELECT count(*) FROM custody_account WHERE collector_id = ?", Integer.class,
				alice.collectorId());
	}

	private ResultActions operate(String action, int attempt, String token) throws Exception {
		return mockMvc.perform(post("/api/v1/admin/packs/" + order.packId() + "/mint/" + action)
				.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
				.content("{\"attempt\":" + attempt + ",\"reason\":\"test reason\"}"));
	}

	private UUID adminId() {
		return jdbc.queryForObject("SELECT user_id FROM platform_user WHERE email = 'padmin@example.com'", UUID.class);
	}

	private void ageAttempts() {
		jdbc.update("UPDATE pack_mint SET progressed_at = now() - interval '2 hours' WHERE pack_id = ?", order.packId());
	}

	private void stick() {
		ageAttempts();
		mints.markStuck(Duration.ofHours(1));
		assertThat(stuckReason()).isEqualTo("NO_PROGRESS");
	}

	private String stuckReason() {
		return jdbc.queryForObject("SELECT max(stuck_reason) FROM pack_mint WHERE pack_id = ?", String.class,
				order.packId());
	}

	private String attemptStatus(int attempt) {
		return jdbc.queryForObject("SELECT mint_status FROM pack_mint WHERE pack_id = ? AND attempt = ?", String.class,
				order.packId(), attempt);
	}

	private int operatorActions() {
		return jdbc.queryForObject("SELECT count(*) FROM pack_mint_operator_action WHERE pack_id = ?", Integer.class,
				order.packId());
	}

	private int tokens() {
		return jdbc.queryForObject("SELECT count(*) FROM blockchain_token WHERE adc_id IN "
				+ "(SELECT adc_id FROM pack_adc WHERE pack_id = ?)", Integer.class, order.packId());
	}

	private String key(int attempt) {
		return "pack-mint:" + order.packId() + (attempt == 1 ? "" : ":" + attempt);
	}

	private static MintBatch batch(List<MintCard> cards) {
		return new MintBatch(cards.stream().map(card -> new MintItem(card.adcId(),
				new WalletAddress("0x" + "1".repeat(40)), new ProofHash(card.issuanceHash()),
				new ProofHash(card.passportHash()))).toList());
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
