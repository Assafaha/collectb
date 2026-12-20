package com.example.collectb.vault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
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
import com.example.collectb.adc.service.PackVoidService;
import com.example.collectb.blockchain.model.BurnItem;
import com.example.collectb.blockchain.model.ChainEventPage;
import com.example.collectb.blockchain.model.ChainEventState;
import com.example.collectb.blockchain.model.ChainEventType;
import com.example.collectb.blockchain.model.ObservedChainEvent;
import com.example.collectb.blockchain.model.TransactionHash;
import com.example.collectb.blockchain.model.TokenRef;
import com.example.collectb.blockchain.model.WalletAddress;
import com.example.collectb.blockchain.provider.ChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainScenario;
import com.example.collectb.blockchain.service.BlockchainPort;
import com.example.collectb.blockchain.service.BlockchainReconciler;
import com.example.collectb.blockchain.service.BlockchainService;
import com.example.collectb.blockchain.service.BurnNotReadyException;
import com.example.collectb.blockchain.service.IdempotencyConflictException;
import com.example.collectb.commerce.mock.MockPaymentProvider;
import com.example.collectb.commerce.service.CheckoutHoldService;
import com.example.collectb.commerce.service.HoldOrder;
import com.example.collectb.commerce.service.PurchaseService;
import com.example.collectb.commerce.service.RawProviderEvent;
import com.example.collectb.pack.PackFixtures;
import com.example.collectb.pack.PackFixtures.Slot;
import com.example.collectb.pack.PackRecordForger;
import com.example.collectb.packmint.PackBurnOrchestrator;
import com.example.collectb.packmint.PackMintOrchestrator;

/**
 * PK-34c: the tokens of a refunded pack are burned, once. Runs on the sandbox chain, which moves only when a test mines,
 * and the job is stepped by hand. The pack is voided directly: the refund itself is {@code PackRefundIT}'s subject.
 */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.commerce.purchase.recovery-enabled=false", "collectb.commerce.reconciliation.enabled=false",
		"collectb.pack-mint.enabled=true", "collectb.pack-mint.interval=PT24H", "collectb.pack-transfer.enabled=false",
		"collectb.pack-burn.enabled=true", "collectb.pack-burn.interval=PT24H",
		"collectb.blockchain.reconciliation.enabled=false", "collectb.blockchain.sandbox.block-time=PT0S" })
@ExtendWith(OutputCaptureExtension.class)
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class PackBurnIT {

	private static final String PACKS = "/api/v1/collectors/me/packs";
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
	private PackBurnOrchestrator burns;
	@Autowired
	private PackVoidService voids;
	@Autowired
	private PlatformTransactionManager txManager;
	@Autowired
	private DataSource dataSource;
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
		assertThat(minted()).as("the pack is minted before it can be refunded").isTrue();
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
		jdbc.update("DELETE FROM blockchain_burn_item");
		jdbc.update("DELETE FROM blockchain_burn");
		jdbc.update("DELETE FROM blockchain_transfer_item");
		jdbc.update("DELETE FROM blockchain_transfer");
		jdbc.update("DELETE FROM blockchain_token WHERE token_id IN " + tokens);
		jdbc.update("DELETE FROM blockchain_mint_request r WHERE r.request_key LIKE 'pack-mint:%' AND NOT EXISTS "
				+ "(SELECT 1 FROM blockchain_token t WHERE t.request_key = r.request_key)");
		PackRecordForger.run(jdbc, "DELETE FROM pack_transfer WHERE pack_id IN " + packs,
				"DELETE FROM pack_refund WHERE pack_id IN " + packs,
				"DELETE FROM pack_void WHERE pack_id IN " + packs,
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
	void theTokensOfARefundedPackAreBurnedExactlyOnce() {
		refund();
		assertThat(chainStatus()).isEqualTo("PENDING");

		burns.runOnce();
		assertThat(chainStatus()).isEqualTo("SUBMITTED");
		assertThat(tokenStatuses()).containsOnly("BURN_PENDING");
		sandbox().mine(3);
		CompletableFuture.allOf(CompletableFuture.runAsync(burns::runOnce), CompletableFuture.runAsync(burns::runOnce))
				.join();
		burns.runOnce();

		assertThat(chainStatus()).isEqualTo("CONFIRMED");
		assertThat(tokenStatuses()).hasSize(CARDS).containsOnly("BURNED");
		assertThat(requests()).isOne();
		reconcile();
		assertThat(burnEvents()).hasSize(CARDS).containsOnly("MATCHED");
	}

	@Test
	void anAnswerLostAfterTheChainTookTheBurnIsReconciled() {
		refund();
		scenario.failAfterSubmitNext(1);

		burns.runOnce();
		assertThat(chainStatus()).as("the outcome is unknown").isEqualTo("PENDING");
		assertThat(requests()).as("but the request is on record").isOne();
		sandbox().mine(3);
		reconcile();
		assertThat(flags()).containsOnlyNulls();
		burns.runOnce();

		assertThat(chainStatus()).isEqualTo("CONFIRMED");
		assertThat(jdbc.queryForObject("SELECT send_count FROM blockchain_burn", Integer.class)).isOne();
		reconcile();
		assertThat(burnEvents()).containsOnly("MATCHED");
		assertThat(flags()).containsOnlyNulls();
	}

	@Test
	void aBurnThatFailedIsTriedAgainUnderANewKey() {
		refund();
		scenario.failOnChainNext(1);
		burns.runOnce();
		sandbox().mine(3);
		burns.runOnce();
		assertThat(chainStatus()).isEqualTo("FAILED");
		assertThat(tokenStatuses()).as("a failed burn releases its tokens").containsOnly("MINTED");

		burns.runOnce();
		assertThat(requests()).as("not before the retry is due").isOne();
		jdbc.update("UPDATE pack_void SET chain_next_at = now() - interval '1 second' WHERE pack_id = ?",
				order.packId());
		burns.runOnce();
		sandbox().mine(3);
		burns.runOnce();

		assertThat(chainStatus()).isEqualTo("CONFIRMED");
		assertThat(jdbc.queryForList("SELECT request_key FROM blockchain_burn ORDER BY request_key", String.class))
				.containsExactly(key(1), key(2));
	}

	@Test
	void aBurnThatDoesNotFinishAlertsOnce(CapturedOutput output) {
		refund();
		scenario.stallNext(1);
		burns.runOnce();
		String alert = "pack_burn_stuck pack_id=" + order.packId();
		assertThat(output.getAll()).doesNotContain(alert);

		PackRecordForger.run(jdbc, "UPDATE pack_void SET created_at = now() - interval '2 hours' WHERE pack_id = '"
				+ order.packId() + "'");
		burns.runOnce();
		burns.runOnce();

		assertThat(output.getAll().split(alert, -1)).hasSize(2);
	}

	@Test
	void ourOwnBurnStaysOursThroughAReorg() {
		refund();
		burns.runOnce();
		sandbox().mine(1);
		burns.runOnce();
		reconcile();
		sandbox().reorg(1);
		reconcile();
		sandbox().mine(3);
		burns.runOnce();
		reconcile();

		assertThat(chainStatus()).isEqualTo("CONFIRMED");
		assertThat(burnEvents()).containsOnly("MATCHED");
		assertThat(flags()).containsOnlyNulls();
	}

	@Test
	void aBurnThePlatformDidNotAskForIsFlagged() {
		chain.submitBurn(List.of(new BurnItem(firstToken(), new WalletAddress(owner()))), "not-ours");
		sandbox().mine(3);

		reconcile();

		assertThat(flags()).contains("UNEXPECTED_BURN");
	}

	@Test
	void aForeignBurnSeenRevertedFirstIsStillFlaggedOnceConfirmed() {
		blockchain.submitBurn(cards(), "open");
		TokenRef token = firstToken();
		ChainProvider feed = mock(ChainProvider.class);
		when(feed.findMint(any(), any())).thenReturn(Optional.empty());
		when(feed.events(any(), anyInt())).thenReturn(page(token, ChainEventState.REVERTED, "one"),
				page(token, ChainEventState.CONFIRMED, "two"));
		BlockchainReconciler replay = new BlockchainReconciler(JdbcClient.create(dataSource),
				new TransactionTemplate(txManager), feed, (BlockchainService) blockchain);

		replay.run("replay", 500, Duration.ofHours(1), Duration.ofHours(1));
		replay.run("replay", 500, Duration.ofHours(1), Duration.ofHours(1));
		assertThat(burnEvents()).containsExactly("NEW");

		jdbc.update("UPDATE blockchain_burn SET burn_state = 'FAILED', failure_code = 'EXPIRED'");
		reconcile();
		assertThat(flags()).contains("UNEXPECTED_BURN");
	}

	@Test
	void concurrentFirstSendsMakeOneRequest() {
		refund();

		CompletableFuture.allOf(CompletableFuture.runAsync(burns::runOnce), CompletableFuture.runAsync(burns::runOnce))
				.join();
		burns.runOnce();
		sandbox().mine(3);
		burns.runOnce();
		reconcile();

		assertThat(chainStatus()).isEqualTo("CONFIRMED");
		assertThat(requests()).isOne();
		assertThat(burnEvents()).hasSize(CARDS).containsOnly("MATCHED");
	}

	@Test
	void aRefusedFirstSendIsAFailedAttempt() {
		refund();
		scenario.rejecting(true);

		burns.runOnce();

		assertThat(chainStatus()).isEqualTo("FAILED");
		assertThat(tokenStatuses()).containsOnly("MINTED");
	}

	@Test
	void aRefundThatNeedsNoBurnIsLeftAlone() {
		refund();
		jdbc.update("UPDATE pack_void SET chain_status = 'NOT_REQUIRED' WHERE pack_id = ?", order.packId());

		burns.runOnce();

		assertThat(requests()).isZero();
		assertThat(chainStatus()).isEqualTo("NOT_REQUIRED");
	}

	@Test
	void aFlaggedTokenOfARefundedPackIsStillBurned() {
		jdbc.update("""
				UPDATE blockchain_token SET mismatch_code = 'UNEXPECTED_TRANSFER', mismatch_at = now()
				WHERE adc_id IN (SELECT adc_id FROM pack_adc WHERE pack_id = ?)
				""", order.packId());
		refund();

		burns.runOnce();
		sandbox().mine(3);
		burns.runOnce();

		assertThat(chainStatus()).isEqualTo("CONFIRMED");
	}

	@Test
	void tokensBeingBurnedOrBurnedCannotBeTakenByAnotherKey() {
		WalletAddress to = new WalletAddress("0x" + "2".repeat(40));
		blockchain.submitBurn(cards(), "first");

		assertThatThrownBy(() -> blockchain.submitBurn(cards(), "second")).isInstanceOf(BurnNotReadyException.class);
		assertThatThrownBy(() -> blockchain.submitBurn(cards().subList(0, 1), "first"))
				.isInstanceOf(IdempotencyConflictException.class);
		sandbox().mine(3);
		blockchain.findBurn("first");
		assertThatThrownBy(() -> blockchain.submitBurn(cards(), "third")).isInstanceOf(BurnNotReadyException.class);
		assertThatThrownBy(() -> blockchain.submitTransfer(cards(), to, "move"))
				.hasMessageContaining("moving or held");
	}

	// ---- helpers ----

	private static ChainEventPage page(TokenRef token, ChainEventState state, String cursor) {
		return new ChainEventPage(List.of(new ObservedChainEvent(ChainEventType.BURN,
				new TransactionHash("0x" + "a".repeat(64)), 5, 0, token, new WalletAddress("0x" + "1".repeat(40)), null,
				state == ChainEventState.CONFIRMED ? 3 : 0, state)), cursor);
	}

	private void refund() {
		new TransactionTemplate(txManager).executeWithoutResult(s -> voids.voidSealedPack(order.packId(), alice.collectorId()));
	}

	private SandboxChainProvider sandbox() {
		return (SandboxChainProvider) chain;
	}

	private void reconcile() {
		reconciler.run("pk34c-test", 500, Duration.ofHours(1), Duration.ofHours(1));
	}

	private boolean minted() {
		return jdbc.queryForObject("""
				SELECT bool_and(a.issuance_status = 'ISSUED') FROM pack_adc pa JOIN adc a ON a.adc_id = pa.adc_id
				WHERE pa.pack_id = ?
				""", Boolean.class, order.packId());
	}

	private String chainStatus() {
		return jdbc.queryForObject("SELECT chain_status FROM pack_void WHERE pack_id = ?", String.class, order.packId());
	}

	private String key(int attempt) {
		return "pack-burn:" + order.packId() + ":" + attempt;
	}

	private int requests() {
		return jdbc.queryForObject("SELECT count(*) FROM blockchain_burn", Integer.class);
	}

	private List<UUID> cards() {
		return jdbc.queryForList("SELECT adc_id FROM pack_adc WHERE pack_id = ? ORDER BY adc_id", UUID.class,
				order.packId());
	}

	private List<String> burnEvents() {
		return jdbc.queryForList("""
				SELECT e.disposition FROM blockchain_event e
				JOIN blockchain_token t ON t.token_number = e.token_number
				JOIN pack_adc pa ON pa.adc_id = t.adc_id
				WHERE e.event_type = 'BURN' AND pa.pack_id = ?
				""", String.class, order.packId());
	}

	private String owner() {
		return tokenColumn("owner_wallet_address").get(0);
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

	private Collector registerCollector() throws Exception {
		String email = "burn-" + UUID.randomUUID() + "@example.com";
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
