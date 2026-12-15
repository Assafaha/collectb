package com.example.collectb.blockchain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.blockchain.model.ProofHash;
import com.example.collectb.blockchain.model.WalletAddress;
import com.example.collectb.blockchain.provider.ChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainScenario;
import com.example.collectb.blockchain.service.BlockchainPort;
import com.example.collectb.blockchain.service.BlockchainReconciler;

/** B-05: records follow the chain, repeated events are safe, and what does not fit is flagged and left alone. */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.blockchain.reconciliation.enabled=false", "collectb.blockchain.sandbox.block-time=PT0S" })
@Import(PostgresTestcontainerConfiguration.class)
class BlockchainReconciliationIT {

	private static final WalletAddress WALLET = new WalletAddress("0x" + "ab".repeat(20));
	private static final ProofHash HASH = new ProofHash("cd".repeat(32));
	private static final Duration NOW = Duration.ZERO;
	private static final Duration LATER = Duration.ofHours(1);

	@Autowired
	private BlockchainPort port;
	@Autowired
	private BlockchainReconciler reconciler;
	@Autowired
	private ChainProvider chain;
	@Autowired
	private SandboxChainScenario scenario;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private javax.sql.DataSource dataSource;
	@Autowired
	private PlatformTransactionManager txManager;

	private UUID templateId;
	private UUID brandId;
	private UUID userId;
	private UUID collectorId;
	private final List<String> keys = new ArrayList<>();
	private final List<String> consumers = new ArrayList<>();

	private SandboxChainProvider sandbox() {
		return (SandboxChainProvider) chain;
	}

	@BeforeEach
	void setUp() {
		scenario.reset();
		var row = jdbc.queryForMap("""
				SELECT t.template_id, c.brand_id FROM collectible_template t
				JOIN collection c ON c.collection_id = t.collection_id ORDER BY t.template_id LIMIT 1
				""");
		templateId = (UUID) row.get("template_id");
		brandId = (UUID) row.get("brand_id");
		userId = UUID.randomUUID();
		collectorId = UUID.randomUUID();
		jdbc.update("INSERT INTO platform_user (user_id, email, display_name) VALUES (?, ?, 'Rec')", userId,
				"rec-" + userId + "@example.test");
		jdbc.update("INSERT INTO collector (collector_id, user_id, display_name) VALUES (?, ?, 'Rec')", collectorId,
				userId);
	}

	@AfterEach
	void cleanUp() {
		scenario.reset();
		jdbc.update("DELETE FROM blockchain_event WHERE token_id IN (SELECT token_id FROM blockchain_token WHERE adc_id IN "
				+ "(SELECT adc_id FROM adc WHERE initial_collector_id = ?))", collectorId);
		jdbc.update("DELETE FROM blockchain_token WHERE adc_id IN (SELECT adc_id FROM adc WHERE initial_collector_id = ?)",
				collectorId);
		for (String key : keys) {
			jdbc.update("DELETE FROM blockchain_mint_request WHERE request_key = ?", key);
		}
		for (String consumer : consumers) {
			jdbc.update("DELETE FROM blockchain_cursor WHERE consumer = ?", consumer);
		}
		jdbc.update("DELETE FROM adc WHERE initial_collector_id = ?", collectorId);
		jdbc.update("DELETE FROM collector WHERE collector_id = ?", collectorId);
		jdbc.update("DELETE FROM platform_user WHERE user_id = ?", userId);
	}

	private static long serial = 7_000_000L;

	private UUID adc() {
		synchronized (BlockchainReconciliationIT.class) {
			serial += 10;
			return jdbc.queryForObject("INSERT INTO adc (template_id, brand_id, initial_collector_id, serial) "
					+ "VALUES (?, ?, ?, ?) RETURNING adc_id", UUID.class, templateId, brandId, collectorId, serial);
		}
	}

	private String key() {
		String key = "rec-" + UUID.randomUUID();
		keys.add(key);
		return key;
	}

	private String consumer() {
		String consumer = "it-" + UUID.randomUUID().toString().substring(0, 8);
		consumers.add(consumer);
		return consumer;
	}

	private String stored(UUID adc, String column) {
		return jdbc.queryForObject("SELECT " + column + "::text FROM blockchain_token WHERE adc_id = ? "
				+ "ORDER BY attempt_no DESC LIMIT 1", String.class, adc);
	}

	private List<String> eventsOf(UUID adc, String column) {
		return jdbc.queryForList("SELECT e." + column + "::text FROM blockchain_event e JOIN blockchain_token t "
				+ "ON t.token_id = e.token_id WHERE t.adc_id = ? ORDER BY e.first_seen_at, e.log_index", String.class,
				adc);
	}

	@Test
	void anOpenMintIsConfirmedFromTheChainAndItsEventIsMatchedToIt() {
		UUID adc = adc();
		port.submitMint(adc, WALLET, HASH, HASH, key());
		sandbox().mine(3);
		String consumer = consumer();
		var result = reconciler.run(consumer, 100, LATER, LATER);
		assertThat(result.refreshed()).isPositive();
		assertThat(stored(adc, "mint_state")).isEqualTo("CONFIRMED");
		assertThat(stored(adc, "last_reconciled_at")).isNotNull();
		assertThat(eventsOf(adc, "disposition")).containsOnly("MATCHED");
		assertThat(stored(adc, "mismatch_code")).isNull();
		assertThat(jdbc.queryForObject("SELECT cursor_value FROM blockchain_cursor WHERE consumer = ?", String.class,
				consumer)).startsWith("sbx:");
	}

	@Test
	void repeatedRedeliveredAndReorderedEventsKeepOneRowEachAndNeverMoveBack() {
		UUID adc = adc();
		port.submitMint(adc, WALLET, HASH, HASH, key());
		sandbox().mine(3);
		String consumer = consumer();
		reconciler.run(consumer, 100, LATER, LATER);
		int rows = jdbc.queryForObject("SELECT count(*) FROM blockchain_event", Integer.class);
		String confirmations = eventsOf(adc, "confirmations").get(0);
		// replay the whole stream, redelivered and reversed
		jdbc.update("UPDATE blockchain_cursor SET cursor_value = '' WHERE consumer = ?", consumer);
		scenario.reorderEvents(true).redeliverNext(3);
		reconciler.run(consumer, 100, LATER, LATER);
		reconciler.run(consumer, 100, LATER, LATER);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_event", Integer.class)).isEqualTo(rows);
		assertThat(eventsOf(adc, "confirmations").get(0)).isEqualTo(confirmations);
		assertThat(eventsOf(adc, "event_state")).containsOnly("CONFIRMED");
		assertThat(eventsOf(adc, "delivery_count").get(0)).isNotEqualTo("1");
		assertThat(stored(adc, "mint_state")).isEqualTo("CONFIRMED");
		assertThat(stored(adc, "mismatch_code")).isNull();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_token WHERE adc_id = ?", Integer.class, adc))
				.isEqualTo(1);
	}

	@Test
	void aMintWhoseAnswerWasLostIsFoundAtTheChain() {
		UUID adc = adc();
		scenario.failAfterSubmitNext(1);
		String lostKey = key();
		assertThatThrownBy(() -> port.submitMint(adc, WALLET, HASH, HASH, lostKey));
		assertThat(stored(adc, "mint_state")).isEqualTo("SUBMITTED");
		sandbox().mine(3);
		reconciler.run(consumer(), 100, LATER, LATER);
		assertThat(stored(adc, "mint_state")).isEqualTo("CONFIRMED");
	}

	@Test
	void aMintTheChainNeverSawIsSubmittedAgainWithItsKeyAfterTheWait() {
		UUID adc = adc();
		String key = key();
		scenario.failNext(1);
		assertThatThrownBy(() -> port.submitMint(adc, WALLET, HASH, HASH, key));
		assertThat(chain.findMint(key, adc)).isEmpty();
		var early = reconciler.run(consumer(), 100, LATER, LATER);
		assertThat(early.resubmitted()).isZero();
		assertThat(chain.findMint(key, adc)).as("not before the wait is over").isEmpty();
		var late = reconciler.run(consumer(), 100, NOW, LATER);
		assertThat(late.resubmitted()).isEqualTo(1);
		assertThat(chain.findMint(key, adc)).isPresent();
		sandbox().mine(3);
		reconciler.run(consumer(), 100, NOW, LATER);
		assertThat(stored(adc, "mint_state")).isEqualTo("CONFIRMED");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_token WHERE adc_id = ?", Integer.class, adc))
				.isEqualTo(1);
	}

	@Test
	void aMintThatFailedOnTheChainIsRecordedFailed() {
		UUID adc = adc();
		scenario.failOnChainNext(1);
		port.submitMint(adc, WALLET, HASH, HASH, key());
		sandbox().mine(2);
		reconciler.run(consumer(), 100, LATER, LATER);
		assertThat(stored(adc, "mint_state")).isEqualTo("FAILED");
		assertThat(stored(adc, "failure_code")).isEqualTo("CONTRACT_ERROR");
	}

	@Test
	void aConfirmedMintReportedRevertedIsFlaggedNotChanged() {
		UUID adc = adc();
		port.submitMint(adc, WALLET, HASH, HASH, key());
		sandbox().mine(3);
		String consumer = consumer();
		reconciler.run(consumer, 100, LATER, LATER);
		assertThat(stored(adc, "mint_state")).isEqualTo("CONFIRMED");
		String tx = stored(adc, "mint_tx_hash");
		sandbox().reorg(3);
		reconciler.run(consumer, 100, LATER, LATER);
		assertThat(stored(adc, "mint_state")).as("never silently stepped back").isEqualTo("CONFIRMED");
		assertThat(stored(adc, "mint_tx_hash")).isEqualTo(tx);
		assertThat(stored(adc, "mismatch_code")).isEqualTo("CONFIRMED_MINT_REVERTED");
		assertThat(stored(adc, "mismatch_at")).isNotNull();
		assertThat(eventsOf(adc, "disposition")).contains("MISMATCH");
		assertThat(eventsOf(adc, "event_state")).as("the confirmed event is not rewritten").contains("CONFIRMED");
	}

	@Test
	void aMintToAnotherWalletThanRecordedIsFlagged() {
		UUID adc = adc();
		port.submitMint(adc, WALLET, HASH, HASH, key());
		sandbox().mine(3);
		String other = "0x" + "99".repeat(20);
		jdbc.update("UPDATE blockchain_token SET mint_wallet_address = ? WHERE adc_id = ?", other, adc);
		reconciler.run(consumer(), 100, LATER, LATER);
		assertThat(stored(adc, "mismatch_code")).isEqualTo("MINT_WALLET_DIFFERS");
		assertThat(stored(adc, "mint_wallet_address")).as("left as it was").isEqualTo(other);
		assertThat(eventsOf(adc, "disposition")).containsOnly("MISMATCH");
	}

	@Test
	void eventsOfTokensThePlatformDidNotMintAreIgnoredAfterTheGrace() {
		UUID adc = adc();
		port.submitMint(adc, WALLET, HASH, HASH, key());
		sandbox().mine(3);
		jdbc.update("DELETE FROM blockchain_event");
		// the record forgets its token, as if the event came first
		jdbc.update("UPDATE blockchain_token SET chain = NULL, contract_address = NULL, token_number = NULL, "
				+ "mint_tx_hash = NULL, mint_block_number = NULL, mint_log_index = NULL, mint_state = 'SUBMITTED', "
				+ "confirmations = 0, token_status = 'PENDING', owner_wallet_address = NULL WHERE adc_id = ?", adc);
		scenario.stallNext(0);
		var kept = reconciler.run(consumer(), 100, LATER, LATER);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_event WHERE disposition = 'IGNORED'",
				Integer.class)).isZero();
		assertThat(kept.eventsStored()).isPositive();
		reconciler.run(consumer(), 100, LATER, NOW);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_event WHERE disposition = 'NEW'",
				Integer.class)).isZero();
	}

	@Test
	void concurrentRunsOfOneConsumerStoreEachEventOnce() throws Exception {
		for (int i = 0; i < 3; i++) {
			port.submitMint(adc(), WALLET, HASH, HASH, key());
		}
		sandbox().mine(3);
		String consumer = consumer();
		ExecutorService pool = Executors.newFixedThreadPool(4);
		try {
			List<Future<?>> runs = new ArrayList<>();
			for (int i = 0; i < 4; i++) {
				runs.add(pool.submit(() -> reconciler.run(consumer, 100, LATER, LATER)));
			}
			for (Future<?> run : runs) {
				run.get();
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(jdbc.queryForObject("SELECT count(*) FROM (SELECT tx_hash, log_index FROM blockchain_event "
				+ "GROUP BY 1, 2 HAVING count(*) > 1) d", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_token t JOIN adc a ON a.adc_id = t.adc_id "
				+ "WHERE a.initial_collector_id = ? AND t.mint_state = 'CONFIRMED'", Integer.class, collectorId))
				.isEqualTo(3);
	}

	@Test
	void theReconcilerRefusesToRunInsideATransactionAndChecksItsInput() {
		new TransactionTemplate(txManager).executeWithoutResult(status ->
				assertThatThrownBy(() -> reconciler.run("it-tx", 10, LATER, LATER)).isInstanceOf(IllegalStateException.class));
		assertThatThrownBy(() -> reconciler.run("it-x", 0, LATER, LATER)).isInstanceOf(IllegalArgumentException.class);
	}

	/** Inserts an event as the feed would have stored it, for the token the record of ADC {@code adc} holds. */
	private void event(UUID adc, String type, String state, String tx, long block, String from, String to) {
		jdbc.update("INSERT INTO blockchain_event (tx_hash, log_index, block_number, event_type, chain, contract_address, "
				+ "token_number, from_address, to_address, confirmations, event_state) "
				+ "SELECT ?, 0, ?, ?, chain, contract_address, token_number, ?, ?, 3, ? FROM blockchain_token WHERE adc_id = ?",
				tx, block, type, from, to, state, adc);
	}

	private UUID confirmed() {
		UUID adc = adc();
		port.submitMint(adc, WALLET, HASH, HASH, key());
		sandbox().mine(3);
		reconciler.run(consumer(), 100, LATER, LATER);
		assertThat(stored(adc, "mint_state")).isEqualTo("CONFIRMED");
		return adc;
	}

	@Test
	void anEventThatCameBeforeItsRecordKnewTheTokenIsMatchedLaterAndNotIgnored() {
		UUID adc = adc();
		String key = key();
		port.submitMint(adc, WALLET, HASH, HASH, key);
		sandbox().mine(3);
		var view = chain.findMint(key, adc).orElseThrow();
		// the event is stored first; the record learns its token only at the refresh that follows
		jdbc.update("DELETE FROM blockchain_event");
		jdbc.update("INSERT INTO blockchain_event (tx_hash, log_index, block_number, event_type, chain, contract_address, "
				+ "token_number, to_address, confirmations, event_state, first_seen_at) VALUES (?, 0, ?, 'MINT', ?, ?, ?, ?, 3, "
				+ "'CONFIRMED', CURRENT_TIMESTAMP - interval '2 hours')", view.transactionHash().value(), view.blockNumber(),
				view.token().chain(), view.token().contract().value(), view.token().tokenId(), WALLET.value());
		reconciler.run(consumer(), 1, LATER, NOW);
		assertThat(eventsOf(adc, "disposition")).as("matched, although older than the grace").containsOnly("MATCHED");
	}

	@Test
	void aTransferOrBurnOfAPlatformTokenIsFlagged() {
		UUID adc = confirmed();
		event(adc, "TRANSFER", "CONFIRMED", "0x" + "11".repeat(32), 50, WALLET.value(), "0x" + "77".repeat(20));
		reconciler.run(consumer(), 100, LATER, LATER);
		assertThat(stored(adc, "mismatch_code")).isEqualTo("UNEXPECTED_TRANSFER");
		assertThat(stored(adc, "mint_state")).isEqualTo("CONFIRMED");
		UUID second = confirmed();
		event(second, "BURN", "CONFIRMED", "0x" + "22".repeat(32), 51, WALLET.value(), null);
		reconciler.run(consumer(), 100, LATER, LATER);
		assertThat(stored(second, "mismatch_code")).isEqualTo("UNEXPECTED_BURN");
	}

	@Test
	void aSecondMintOfAConfirmedTokenInAnotherTransactionIsFlagged() {
		UUID adc = confirmed();
		event(adc, "MINT", "CONFIRMED", "0x" + "33".repeat(32), 60, null, WALLET.value());
		reconciler.run(consumer(), 100, LATER, LATER);
		assertThat(stored(adc, "mismatch_code")).isEqualTo("MINT_DUPLICATE");
	}

	@Test
	void theSameTransactionInAnotherBlockAfterAReorgIsNotAMismatch() {
		UUID adc = adc();
		String key = key();
		port.submitMint(adc, WALLET, HASH, HASH, key);
		sandbox().mine(1);
		reconciler.run(consumer(), 100, LATER, LATER);
		String tx = stored(adc, "mint_tx_hash");
		jdbc.update("UPDATE blockchain_event SET block_number = block_number + 7 WHERE tx_hash = ?", tx);
		reconciler.run(consumer(), 100, LATER, LATER);
		assertThat(stored(adc, "mismatch_code")).isNull();
	}

	@Test
	void aStaleAnswerBehindTheRecordIsNotAMismatch() {
		UUID adc = adc();
		port.submitMint(adc, WALLET, HASH, HASH, key());
		sandbox().mine(1);
		reconciler.run(consumer(), 100, LATER, LATER);
		assertThat(stored(adc, "mint_state")).isEqualTo("CONFIRMING");
		jdbc.update("UPDATE blockchain_token SET mint_state = 'CONFIRMING' WHERE adc_id = ?", adc);
		var behind = new com.example.collectb.blockchain.model.MintView(adc,
				com.example.collectb.blockchain.model.MintState.SUBMITTED, null, null, null, null, 0, 3, null);
		var stub = new com.example.collectb.blockchain.provider.ChainProvider() {
			public List<com.example.collectb.blockchain.model.MintView> submitMints(
					List<com.example.collectb.blockchain.model.MintItem> items, String requestKey) {
				return List.of(behind);
			}

			public java.util.Optional<com.example.collectb.blockchain.model.MintView> findMint(String requestKey, UUID id) {
				return java.util.Optional.of(behind);
			}

			public com.example.collectb.blockchain.model.ChainEventPage events(String cursor, int limit) {
				return new com.example.collectb.blockchain.model.ChainEventPage(List.of(), cursor);
			}
		};
		var service = new com.example.collectb.blockchain.service.BlockchainService(
				org.springframework.jdbc.core.simple.JdbcClient.create(dataSource), new TransactionTemplate(txManager), stub, 3);
		new BlockchainReconciler(org.springframework.jdbc.core.simple.JdbcClient.create(dataSource),
				new TransactionTemplate(txManager), stub, service).run(consumer(), 100, LATER, LATER);
		assertThat(stored(adc, "mismatch_code")).isNull();
		assertThat(stored(adc, "mint_state")).isEqualTo("CONFIRMING");
	}
}
