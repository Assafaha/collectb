package com.example.collectb.vault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import javax.sql.DataSource;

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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.adc.service.PackMintService;
import com.example.collectb.blockchain.model.ChainEventPage;
import com.example.collectb.blockchain.model.MintItem;
import com.example.collectb.blockchain.model.MintState;
import com.example.collectb.blockchain.model.MintView;
import com.example.collectb.blockchain.model.TokenRef;
import com.example.collectb.blockchain.model.TransferView;
import com.example.collectb.blockchain.model.WalletAddress;
import com.example.collectb.blockchain.provider.ChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainScenario;
import com.example.collectb.blockchain.service.BlockchainException;
import com.example.collectb.blockchain.service.BlockchainPort;
import com.example.collectb.blockchain.service.BlockchainReconciler;
import com.example.collectb.blockchain.service.BlockchainService;
import com.example.collectb.blockchain.service.BlockchainUnavailableException;
import com.example.collectb.blockchain.service.IdempotencyConflictException;
import com.example.collectb.blockchain.service.TransferNotReadyException;
import com.example.collectb.commerce.mock.MockPaymentProvider;
import com.example.collectb.commerce.service.CheckoutHoldService;
import com.example.collectb.commerce.service.HoldOrder;
import com.example.collectb.commerce.service.PurchaseService;
import com.example.collectb.commerce.service.RawProviderEvent;
import com.example.collectb.pack.PackFixtures;
import com.example.collectb.pack.PackFixtures.Slot;
import com.example.collectb.pack.PackRecordForger;
import com.example.collectb.packmint.PackMintOrchestrator;
import com.example.collectb.packmint.PackTransferOrchestrator;

/**
 * PK-34b: after a sealed pack changes hands, its tokens follow on the chain, one transfer at a time and in order. Runs
 * on the sandbox chain, which moves only when a test mines, and both jobs are stepped by hand.
 */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.commerce.purchase.recovery-enabled=false", "collectb.commerce.reconciliation.enabled=false",
		"collectb.pack-mint.enabled=true", "collectb.pack-mint.interval=PT24H", "collectb.pack-transfer.enabled=true",
		"collectb.pack-transfer.interval=PT24H", "collectb.blockchain.reconciliation.enabled=false",
		"collectb.blockchain.sandbox.block-time=PT0S" })
@ExtendWith(OutputCaptureExtension.class)
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class PackTransferChainIT {

	private static final String PACKS = "/api/v1/collectors/me/packs";
	private static final int CARDS = 3;

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private DataSource dataSource;
	@Autowired
	private PlatformTransactionManager txManager;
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
	private PackTransferOrchestrator transfers;
	@Autowired
	private BlockchainPort blockchain;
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
		assertThat(minted()).as("the pack is minted before it can be transferred").isTrue();
	}

	@AfterEach
	void cleanUp() {
		scenario.reset();
		String packs = "(SELECT pack_id FROM pack WHERE brand_id = '" + brandId + "')";
		String adcs = "(SELECT adc_id FROM adc WHERE brand_id = '" + brandId + "')";
		String sales = "(SELECT transaction_id FROM transaction WHERE brand_id = '" + brandId + "')";
		String tokens = "(SELECT token_id FROM blockchain_token WHERE adc_id IN " + adcs + ")";
		jdbc.update("DELETE FROM outbox_event WHERE aggregate_id IN " + packs);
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
	void aPacksTransfersReachTheChainInOrderAndTheNextWaitsForTheLastToConfirm() throws Exception {
		give(alice, bob);
		transfers.runOnce();
		assertThat(statuses()).containsExactly("SUBMITTED");
		giveRefused(bob, carol);

		sandbox().mine(3);
		transfers.runOnce();
		assertThat(statuses()).containsExactly("CONFIRMED");

		give(bob, carol);
		assertThat(statuses()).containsExactly("CONFIRMED", "PENDING");
		assertConfirming(true);
		transfers.runOnce();
		assertThat(statuses()).containsExactly("CONFIRMED", "SUBMITTED");
		assertThat(wallet(2, "from_address")).isEqualTo(wallet(1, "to_address"));
		assertConfirming(true);

		sandbox().mine(3);
		transfers.runOnce();
		assertThat(statuses()).containsExactly("CONFIRMED", "CONFIRMED");
		assertThat(owners()).hasSize(CARDS).containsOnly(wallet(2, "to_address"));
		assertThat(tokenStatuses()).containsOnly("TRANSFERRED");
		assertConfirming(false);
		// the passport names no owner, so a transfer makes no version (A-10)
		assertThat(jdbc.queryForList("SELECT p.current_version FROM digital_passport p JOIN pack_adc c ON c.adc_id = p.adc_id "
				+ "WHERE c.pack_id = ?", Integer.class, order.packId())).hasSize(CARDS).containsOnly(1);
	}

	@Test
	void theTokensChangeOwnerOnlyWhenTheTransferIsConfirmed() throws Exception {
		List<String> before = owners();
		give(alice, bob);

		transfers.runOnce();
		sandbox().mine(1);
		transfers.runOnce();

		assertThat(owners()).isEqualTo(before);
		assertThat(tokenStatuses()).containsOnly("TRANSFER_PENDING");
	}

	@Test
	void aFailedTransferIsRetriedUnderANewKeyAndTheNextWaitsForIt() throws Exception {
		give(alice, bob);
		scenario.failOnChainNext(1);

		transfers.runOnce();
		sandbox().mine(3);
		transfers.runOnce();
		assertThat(statuses()).containsExactly("FAILED");
		assertThat(tokenStatuses()).as("a failed transfer releases its tokens").containsOnly("MINTED");
		giveRefused(bob, carol);

		transfers.runOnce();
		transfers.runOnce();
		assertThat(statuses()).as("nothing happens before the retry is due").containsExactly("FAILED");
		assertThat(requests()).isOne();

		jdbc.update("UPDATE pack_transfer SET chain_next_at = now() - interval '1 second' WHERE pack_id = ?",
				order.packId());
		transfers.runOnce();
		assertThat(statuses()).containsExactly("SUBMITTED");
		assertThat(jdbc.queryForList("SELECT request_key FROM blockchain_transfer ORDER BY request_key", String.class))
				.containsExactly(key(1, 1), key(1, 2));

		sandbox().mine(3);
		transfers.runOnce();
		assertThat(statuses()).containsExactly("CONFIRMED");
		give(bob, carol);
	}

	@Test
	void aRefusedFirstSendIsAFailedAttempt() throws Exception {
		give(alice, bob);
		scenario.rejecting(true);

		transfers.runOnce();

		assertThat(statuses()).containsExactly("FAILED");
		assertThat(tokenStatuses()).containsOnly("MINTED");
	}

	@Test
	void anAnswerLostAfterTheChainTookTheTransferIsReconciled() throws Exception {
		give(alice, bob);
		scenario.failAfterSubmitNext(1);

		transfers.runOnce();
		assertThat(statuses()).as("the outcome is unknown").containsExactly("PENDING");
		assertThat(requests()).as("but the request is on record").isOne();

		transfers.runOnce();
		assertThat(statuses()).containsExactly("SUBMITTED");
		sandbox().mine(3);
		transfers.runOnce();

		assertThat(statuses()).containsExactly("CONFIRMED");
		assertThat(requests()).as("no second transfer was asked for").isOne();
	}

	@Test
	void aCrashBeforeTheProgressWasRecordedSendsNothingTwice() throws Exception {
		give(alice, bob);
		transfers.runOnce();
		jdbc.update("UPDATE pack_transfer SET chain_status = 'PENDING', chain_sent_at = NULL WHERE pack_id = ?",
				order.packId());

		sandbox().mine(3);
		transfers.runOnce();

		assertThat(statuses()).containsExactly("CONFIRMED");
		assertThat(requests()).isOne();
	}

	@Test
	void aRefusedRepeatOfASendLeavesTheTransferOpen() throws Exception {
		List<UUID> adcs = cards();
		WalletAddress to = new WalletAddress("0x" + "2".repeat(40));
		BlockchainService service = new BlockchainService(JdbcClient.create(dataSource),
				new TransactionTemplate(txManager), new TwoAnswers(), 3);

		assertThatThrownBy(() -> service.submitTransfer(adcs, to, "repeat")).isInstanceOf(BlockchainUnavailableException.class);
		assertThatThrownBy(() -> service.submitTransfer(adcs, to, "repeat")).isInstanceOf(BlockchainUnavailableException.class);

		assertThat(jdbc.queryForMap("SELECT transfer_state, send_count FROM blockchain_transfer"))
				.containsEntry("transfer_state", "SUBMITTED").containsEntry("send_count", 2);
		assertThat(tokenStatuses()).containsOnly("TRANSFER_PENDING");
	}

	@Test
	void tokensThatAreMovingCannotBeTakenByAnotherKey() {
		WalletAddress to = new WalletAddress("0x" + "2".repeat(40));
		blockchain.submitTransfer(cards(), to, "first");

		assertThatThrownBy(() -> blockchain.submitTransfer(cards(), to, "second"))
				.isInstanceOf(TransferNotReadyException.class);
		assertThatThrownBy(() -> blockchain.submitTransfer(cards(), new WalletAddress("0x" + "3".repeat(40)), "first"))
				.isInstanceOf(IdempotencyConflictException.class);
		assertThat(requests()).isOne();
	}

	@Test
	void nothingIsCreatedOrSentForASuspendedRecipient() throws Exception {
		give(alice, bob);
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", bob.collectorId());

		transfers.runOnce();
		transfers.runOnce();
		assertThat(statuses()).containsExactly("PENDING");
		assertThat(requests()).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM custody_account WHERE collector_id = ?", Integer.class,
				bob.collectorId())).isZero();

		jdbc.update("UPDATE collector SET account_status = 'ACTIVE' WHERE collector_id = ?", bob.collectorId());
		transfers.runOnce();
		assertThat(statuses()).containsExactly("SUBMITTED");
	}

	@Test
	void aPackWithAFrozenCardIsNotSent() throws Exception {
		give(alice, bob);
		jdbc.update("""
				UPDATE adc SET asset_status = 'FROZEN'
				WHERE adc_id = (SELECT adc_id FROM pack_adc WHERE pack_id = ? AND position = 2)
				""", order.packId());

		transfers.runOnce();

		assertThat(statuses()).containsExactly("PENDING");
		assertThat(requests()).isZero();
	}

	@Test
	void aPackOpenedWhileItsTransferConfirmsStillGetsItsTokens() throws Exception {
		give(alice, bob);
		transfers.runOnce();

		as(bob, post(PACKS + "/" + order.packId() + "/open")).andExpect(status().isOk());
		sandbox().mine(3);
		transfers.runOnce();

		assertThat(statuses()).containsExactly("CONFIRMED");
		assertThat(owners()).containsOnly(wallet(1, "to_address"));
	}

	@Test
	void aTransferThatDoesNotFinishAlertsOnce(CapturedOutput output) throws Exception {
		give(alice, bob);
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", bob.collectorId());
		transfers.runOnce();
		assertThat(output.getAll()).doesNotContain("pack_transfer_stuck transfer_id=" + transferId(1));

		jdbc.update("UPDATE pack_transfer SET chain_progressed_at = now() - interval '2 hours' WHERE pack_id = ?",
				order.packId());
		transfers.runOnce();
		transfers.runOnce();

		assertThat(output.getAll().split("pack_transfer_stuck transfer_id=" + transferId(1), -1)).hasSize(2);
	}

	@Test
	void reconciliationRecognisesTheTransfersThePlatformMade() throws Exception {
		give(alice, bob);
		transfers.runOnce();
		sandbox().mine(1);
		reconcile();
		sandbox().mine(2);
		reconcile();
		transfers.runOnce();
		reconcile();

		assertThat(statuses()).containsExactly("CONFIRMED");
		assertThat(jdbc.queryForList("""
				SELECT e.disposition FROM blockchain_event e
				JOIN blockchain_token t ON t.token_number = e.token_number
				JOIN pack_adc pa ON pa.adc_id = t.adc_id
				WHERE e.event_type = 'TRANSFER' AND pa.pack_id = ?
				""", String.class, order.packId()))
				.isNotEmpty().containsOnly("MATCHED");
		assertThat(flags()).containsOnlyNulls();
	}

	@Test
	void reconciliationFlagsATransferThePlatformDidNotAskFor() {
		TokenRef token = firstToken();
		chain.submitTransfer(List.of(token), new WalletAddress(owners().get(0)), new WalletAddress("0x" + "4".repeat(40)),
				"not-ours");
		sandbox().mine(3);

		reconcile();

		assertThat(flags()).contains("UNEXPECTED_TRANSFER");
		assertThatThrownBy(() -> blockchain.submitTransfer(cards(), new WalletAddress("0x" + "2".repeat(40)), "after"))
				.isInstanceOf(TransferNotReadyException.class);
	}

	@Test
	void reconciliationFlagsAConfirmedTransferThatTheChainTookBack() throws Exception {
		give(alice, bob);
		transfers.runOnce();
		sandbox().mine(3);
		transfers.runOnce();
		reconcile();
		assertThat(flags()).containsOnlyNulls();

		sandbox().reorg(3);
		reconcile();

		assertThat(flags()).containsOnly("CONFIRMED_TRANSFER_REVERTED");
	}

	@Test
	void aForeignTransferOnTheSameRouteWaitsForOursToSettleAndIsThenFlagged() {
		WalletAddress to = new WalletAddress("0x" + "2".repeat(40));
		blockchain.submitTransfer(cards(), to, "open");
		String foreign = observed(owners().get(0), to.value(), "a", "CONFIRMED");

		reconcile();
		assertThat(disposition(foreign)).as("it may still turn out to be ours").isEqualTo("NEW");
		assertThat(flags()).containsOnlyNulls();

		jdbc.update("UPDATE blockchain_transfer SET transfer_state = 'FAILED', failure_code = 'EXPIRED'");
		reconcile();
		assertThat(disposition(foreign)).isEqualTo("MISMATCH");
		assertThat(flags()).contains("UNEXPECTED_TRANSFER");
	}

	@Test
	void theEventsOfATransactionThatAReorgReplacedAreStillOurs() {
		WalletAddress to = new WalletAddress("0x" + "2".repeat(40));
		blockchain.submitTransfer(cards(), to, "moved");
		jdbc.update("INSERT INTO blockchain_transfer_hash VALUES ('moved', ?)", hashOf("b"));
		jdbc.update("""
				UPDATE blockchain_transfer SET transfer_state = 'CONFIRMED', confirmations = 3, tx_hash = ?, block_number = 9
				""", hashOf("c"));
		String replaced = observed(owners().get(0), to.value(), "b", "CONFIRMING");
		String dropped = observed(owners().get(0), to.value(), "d", "REVERTED");

		reconcile();

		assertThat(disposition(replaced)).isEqualTo("MATCHED");
		assertThat(disposition(dropped)).as("a revert of another transaction on a route that was used before")
				.isEqualTo("MATCHED");
		assertThat(flags()).containsOnlyNulls();
	}

	@Test
	void aTokenFlaggedAfterTheRequestWasStoredIsNotSentAgain() {
		WalletAddress to = new WalletAddress("0x" + "2".repeat(40));
		blockchain.submitTransfer(cards(), to, "flagged-later");
		jdbc.update("""
				UPDATE blockchain_token SET mismatch_code = 'UNEXPECTED_TRANSFER', mismatch_at = now()
				WHERE token_id IN (SELECT token_id FROM blockchain_transfer_item)
				""");

		assertThatThrownBy(() -> blockchain.submitTransfer(cards(), to, "flagged-later"))
				.isInstanceOf(TransferNotReadyException.class);
		assertThat(jdbc.queryForMap("SELECT transfer_state, send_count FROM blockchain_transfer"))
				.containsEntry("transfer_state", "SUBMITTED").containsEntry("send_count", 1);
	}

	@Test
	void askingHowFarATransferHasComeDoesNotPostponeItsReSend() throws Exception {
		give(alice, bob);
		scenario.stallNext(1);
		transfers.runOnce();
		jdbc.update("UPDATE pack_transfer SET chain_sent_at = now() - interval '90 seconds' WHERE pack_id = ?",
				order.packId());

		transfers.runOnce();
		assertThat(sends()).as("not due yet").isOne();
		assertThat(jdbc.queryForObject("SELECT chain_sent_at < now() - interval '80 seconds' FROM pack_transfer "
				+ "WHERE pack_id = ?", Boolean.class, order.packId())).isTrue();

		jdbc.update("UPDATE pack_transfer SET chain_sent_at = now() - interval '3 minutes' WHERE pack_id = ?",
				order.packId());
		transfers.runOnce();
		assertThat(sends()).isEqualTo(2);
		assertThat(requests()).as("under the same key").isOne();
	}

	// ---- helpers ----

	private int sends() {
		return jdbc.queryForObject("SELECT sum(send_count) FROM blockchain_transfer", Integer.class);
	}

	private String hashOf(String digit) {
		return "0x" + digit.repeat(64);
	}

	/** An event about the pack's first token, as the reconciler would have stored it from the feed. */
	private String observed(String from, String to, String digit, String state) {
		TokenRef token = firstToken();
		jdbc.update("""
				INSERT INTO blockchain_event (tx_hash, log_index, block_number, event_type, chain, contract_address,
					token_number, from_address, to_address, confirmations, event_state)
				VALUES (?, 0, 5, 'TRANSFER', ?, ?, ?, ?, ?, 3, ?)
				""", hashOf(digit), token.chain(), token.contract().value(), token.tokenId(), from, to, state);
		return hashOf(digit);
	}

	private String disposition(String hash) {
		return jdbc.queryForObject("SELECT disposition FROM blockchain_event WHERE tx_hash = ?", String.class, hash);
	}

	/** A chain that loses the answer to the first send and refuses the second. */
	private static final class TwoAnswers implements ChainProvider {

		private int sends;

		@Override
		public TransferView submitTransfer(List<TokenRef> tokens, WalletAddress from, WalletAddress to, String key) {
			if (++sends == 1) {
				throw new BlockchainUnavailableException("lost");
			}
			throw new BlockchainException("refused");
		}

		@Override
		public List<MintView> submitMints(List<MintItem> items, String requestKey) {
			throw new UnsupportedOperationException();
		}

		@Override
		public java.util.Optional<MintView> findMint(String requestKey, UUID adcId) {
			throw new UnsupportedOperationException();
		}

		@Override
		public ChainEventPage events(String cursor, int limit) {
			throw new UnsupportedOperationException();
		}
	}

	private SandboxChainProvider sandbox() {
		return (SandboxChainProvider) chain;
	}

	private void reconcile() {
		reconciler.run("pk34b-test", 500, Duration.ofHours(1), Duration.ofHours(1));
	}

	private boolean minted() {
		return jdbc.queryForObject("""
				SELECT bool_and(a.issuance_status = 'ISSUED') FROM pack_adc pa JOIN adc a ON a.adc_id = pa.adc_id
				WHERE pa.pack_id = ?
				""", Boolean.class, order.packId());
	}

	private void give(Collector from, Collector to) throws Exception {
		as(from, post(PACKS + "/" + order.packId() + "/transfer").header("Idempotency-Key", UUID.randomUUID().toString())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"recipientCollectorId\":\"" + to.collectorId() + "\"}")).andExpect(status().isOk());
	}

	/** Passing the pack on before its last transfer is confirmed on the chain (PK-34g). */
	private void giveRefused(Collector from, Collector to) throws Exception {
		as(from, post(PACKS + "/" + order.packId() + "/transfer").header("Idempotency-Key", UUID.randomUUID().toString())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"recipientCollectorId\":\"" + to.collectorId() + "\"}")).andExpect(status().isConflict());
	}

	private void assertConfirming(boolean expected) throws Exception {
		as(carol, get(PACKS)).andExpect(jsonPath("$.items[0].transferConfirming").value(expected));
	}

	private List<String> statuses() {
		return jdbc.queryForList("SELECT chain_status FROM pack_transfer WHERE pack_id = ? ORDER BY sequence_no",
				String.class, order.packId());
	}

	private UUID transferId(int sequence) {
		return jdbc.queryForObject("SELECT transfer_id FROM pack_transfer WHERE pack_id = ? AND sequence_no = ?",
				UUID.class, order.packId(), sequence);
	}

	private String key(int sequence, int attempt) {
		return "pack-transfer:" + transferId(sequence) + ":" + attempt;
	}

	private String wallet(int sequence, String column) {
		return jdbc.queryForObject("SELECT " + column + " FROM blockchain_transfer WHERE request_key = ?", String.class,
				key(sequence, 1));
	}

	private int requests() {
		return jdbc.queryForObject("SELECT count(*) FROM blockchain_transfer", Integer.class);
	}

	private List<UUID> cards() {
		return jdbc.queryForList("SELECT adc_id FROM pack_adc WHERE pack_id = ?", UUID.class, order.packId());
	}

	private List<String> owners() {
		return tokenColumn("owner_wallet_address");
	}

	private List<String> tokenStatuses() {
		return tokenColumn("token_status");
	}

	private List<String> flags() {
		return tokenColumn("mismatch_code");
	}

	private List<String> tokenColumn(String column) {
		return jdbc.queryForList("SELECT t." + column + " FROM blockchain_token t JOIN pack_adc pa ON pa.adc_id = t.adc_id "
				+ "WHERE pa.pack_id = ? ORDER BY t.adc_id", String.class, order.packId());
	}

	private TokenRef firstToken() {
		return jdbc.queryForObject("""
				SELECT t.chain, t.contract_address, t.token_number FROM blockchain_token t
				JOIN pack_adc pa ON pa.adc_id = t.adc_id WHERE pa.pack_id = ? ORDER BY t.adc_id LIMIT 1
				""", (rs, n) -> new TokenRef(rs.getString(1), new WalletAddress(rs.getString(2)), rs.getString(3)),
				order.packId());
	}

	private org.springframework.test.web.servlet.ResultActions as(Collector collector,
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
