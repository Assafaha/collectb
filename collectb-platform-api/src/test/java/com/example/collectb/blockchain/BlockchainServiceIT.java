package com.example.collectb.blockchain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.blockchain.model.MintBatch;
import com.example.collectb.blockchain.model.MintBatchView;
import com.example.collectb.blockchain.model.MintFailure;
import com.example.collectb.blockchain.model.MintItem;
import com.example.collectb.blockchain.model.MintState;
import com.example.collectb.blockchain.model.MintView;
import com.example.collectb.blockchain.model.ProofHash;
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
import com.example.collectb.blockchain.service.MintInFlightException;

/** B-04: a mint is stored before the chain is called, repeats are safe, and an unknown outcome stays pending. */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false", "collectb.blockchain.reconciliation.enabled=false",
		"collectb.blockchain.sandbox.block-time=PT0S" })
@Import(PostgresTestcontainerConfiguration.class)
class BlockchainServiceIT {

	private static final WalletAddress WALLET = new WalletAddress("0x" + "ab".repeat(20));
	private static final ProofHash HASH = new ProofHash("cd".repeat(32));

	@Autowired
	private BlockchainPort port;
	@Autowired
	private ChainProvider chain;
	@Autowired
	private BlockchainReconciler reconciler;
	@Autowired
	private SandboxChainScenario scenario;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private javax.sql.DataSource dataSource;
	@Autowired
	private org.springframework.transaction.PlatformTransactionManager txManager;

	private UUID templateId;
	private UUID brandId;
	private UUID userId;
	private UUID collectorId;
	private final List<String> keys = new ArrayList<>();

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
		jdbc.update("INSERT INTO platform_user (user_id, email, display_name) VALUES (?, ?, 'Mint')", userId,
				"mint-" + userId + "@example.test");
		jdbc.update("INSERT INTO collector (collector_id, user_id, display_name) VALUES (?, ?, 'Mint')", collectorId,
				userId);
	}

	@AfterEach
	void cleanUp() {
		scenario.reset();
		jdbc.update("DELETE FROM blockchain_token WHERE adc_id IN (SELECT adc_id FROM adc WHERE initial_collector_id = ?)",
				collectorId);
		for (String key : keys) {
			jdbc.update("DELETE FROM blockchain_mint_request WHERE request_key = ?", key);
		}
		jdbc.update("DELETE FROM adc WHERE initial_collector_id = ?", collectorId);
		jdbc.update("DELETE FROM collector WHERE collector_id = ?", collectorId);
		jdbc.update("DELETE FROM platform_user WHERE user_id = ?", userId);
	}

	private static long serial = 9_000_000L;

	private UUID adc() {
		synchronized (BlockchainServiceIT.class) {
			serial += 10;
			return jdbc.queryForObject("INSERT INTO adc (template_id, brand_id, initial_collector_id, serial) "
					+ "VALUES (?, ?, ?, ?) RETURNING adc_id", UUID.class, templateId, brandId, collectorId, serial);
		}
	}

	private String key() {
		String key = "it-" + UUID.randomUUID();
		keys.add(key);
		return key;
	}

	private MintView mint(UUID adc, String key) {
		return port.submitMint(adc, WALLET, HASH, HASH, key);
	}

	private String stored(UUID adc, String column) {
		return jdbc.queryForObject("SELECT " + column + "::text FROM blockchain_token WHERE adc_id = ? "
				+ "ORDER BY attempt_no DESC LIMIT 1", String.class, adc);
	}

	@Test
	void aMintIsStoredPendingThenFollowsTheChainToConfirmed() {
		UUID adc = adc();
		String key = key();
		MintView submitted = mint(adc, key);
		assertThat(submitted.state()).isEqualTo(MintState.SUBMITTED);
		assertThat(stored(adc, "mint_state")).isEqualTo("SUBMITTED");
		assertThat(stored(adc, "token_status")).isEqualTo("PENDING");
		sandbox().mine(1);
		MintView seen = port.findMint(adc).orElseThrow();
		assertThat(seen.state()).isEqualTo(MintState.CONFIRMING);
		assertThat(seen.transactionHash()).isNotNull();
		assertThat(stored(adc, "mint_tx_hash")).isEqualTo(seen.transactionHash().value());
		sandbox().mine(2);
		MintView done = port.findMint(adc).orElseThrow();
		assertThat(done.state()).isEqualTo(MintState.CONFIRMED);
		assertThat(stored(adc, "token_status")).isEqualTo("MINTED");
		assertThat(stored(adc, "owner_wallet_address")).isEqualTo(WALLET.value());
		assertThat(stored(adc, "confirmations")).isEqualTo("3");
		assertThat(port.findMint(UUID.randomUUID())).isEmpty();
	}

	@Test
	void aRepeatedKeyReturnsTheSameMintAndOtherContentOrKindIsAConflict() {
		UUID adc = adc();
		String key = key();
		MintView first = mint(adc, key);
		assertThat(mint(adc, key)).isEqualTo(first);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_token WHERE adc_id = ?", Integer.class, adc))
				.isEqualTo(1);
		assertThatThrownBy(() -> port.submitMint(adc, WALLET, HASH, new ProofHash("ee".repeat(32)), key))
				.isInstanceOf(IdempotencyConflictException.class);
		assertThatThrownBy(() -> port.submitMintBatch(new MintBatch(List.of(item(adc))), key))
				.isInstanceOf(IdempotencyConflictException.class);
		assertThatThrownBy(() -> port.submitMint(adc, WALLET, HASH, HASH, " ")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> port.submitMint(adc, WALLET, HASH, HASH, "x".repeat(201)))
				.isInstanceOf(IllegalArgumentException.class);
	}

	private static MintItem item(UUID adc) {
		return new MintItem(adc, WALLET, HASH, HASH);
	}

	@Test
	void crashAfterSubmitLeavesAPendingRecordThatTheSameKeyAndTheChainReconcile() {
		UUID adc = adc();
		String key = key();
		scenario.failAfterSubmitNext(1);
		assertThatThrownBy(() -> mint(adc, key)).isInstanceOf(BlockchainUnavailableException.class);
		// the intent is stored, the chain has the transaction, the caller never saw the answer
		assertThat(stored(adc, "mint_state")).isEqualTo("SUBMITTED");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_mint_request WHERE request_key = ?",
				Integer.class, key)).isEqualTo(1);
		assertThat(chain.findMint(key, adc)).isPresent();
		// reconciliation can find it without the caller: the open-mints index is exactly this record
		assertThat(jdbc.queryForList("SELECT request_key FROM blockchain_token WHERE mint_state IN "
				+ "('SUBMITTED', 'CONFIRMING', 'REVERTED') AND adc_id = ?", String.class, adc)).containsExactly(key);
		sandbox().mine(3);
		assertThat(port.findMint(adc).orElseThrow().state()).as("refreshed from the chain, no retry needed")
				.isEqualTo(MintState.CONFIRMED);
		assertThat(mint(adc, key).state()).as("the retry returns the final record").isEqualTo(MintState.CONFIRMED);
		assertThat(stored(adc, "token_number")).as("the chain minted it once, under the stored token number")
				.isEqualTo(chain.findMint(key, adc).orElseThrow().token().tokenId());
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_token WHERE adc_id = ?", Integer.class, adc))
				.isEqualTo(1);
	}

	@Test
	void anOutageBeforeTheChainAcceptsLeavesTheIntentAndTheRetryCompletesIt() {
		UUID adc = adc();
		String key = key();
		scenario.failNext(1);
		assertThatThrownBy(() -> mint(adc, key)).isInstanceOf(BlockchainUnavailableException.class);
		assertThat(stored(adc, "mint_state")).isEqualTo("SUBMITTED");
		assertThat(chain.findMint(key, adc)).as("the chain never saw it").isEmpty();
		assertThat(mint(adc, key).state()).isEqualTo(MintState.SUBMITTED);
		assertThat(chain.findMint(key, adc)).isPresent();
		sandbox().mine(1);
		assertThat(chain.findMint(key, adc).orElseThrow().state()).isEqualTo(MintState.CONFIRMING);
	}

	@Test
	void whenTheChainCannotBeReachedAReadReturnsTheStoredRecord() {
		UUID adc = adc();
		mint(adc, key());
		scenario.failNext(1);
		assertThat(port.findMint(adc).orElseThrow().state()).isEqualTo(MintState.SUBMITTED);
	}

	@Test
	void anAdcHasOneLiveMintAndAFailedOneAllowsANewAttempt() {
		UUID adc = adc();
		MintView first = mint(adc, key());
		assertThat(mint(adc, key())).as("another key returns the live mint").isEqualTo(first);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_token WHERE adc_id = ?", Integer.class, adc))
				.isEqualTo(1);
		assertThatThrownBy(() -> port.submitMintBatch(new MintBatch(List.of(item(adc), item(adc()))), key()))
				.isInstanceOf(MintInFlightException.class).satisfies(e -> assertThat(((MintInFlightException) e).adcIds()).containsExactly(adc));
		jdbc.update("UPDATE blockchain_token SET mint_state = 'FAILED', failure_code = 'EXPIRED' WHERE adc_id = ?", adc);
		MintView second = mint(adc, key());
		assertThat(second.state()).isEqualTo(MintState.SUBMITTED);
		assertThat(stored(adc, "attempt_no")).isEqualTo("2");
		assertThat(port.findMint(adc).orElseThrow()).isEqualTo(second);
	}

	@Test
	void aRepeatedKeyKeepsItsOwnResultEvenWhenTheAdcIsLiveUnderAnotherKey() {
		UUID adc = adc();
		String first = key();
		scenario.rejecting(true);
		assertThat(mint(adc, first).state()).isEqualTo(MintState.FAILED);
		scenario.rejecting(false);
		MintView second = mint(adc, key());
		assertThat(second.state()).isEqualTo(MintState.SUBMITTED);
		assertThat(mint(adc, first).state()).as("the first key still answers FAILED").isEqualTo(MintState.FAILED);
		assertThatThrownBy(() -> port.submitMint(adc, WALLET, HASH, new ProofHash("ee".repeat(32)), first))
				.isInstanceOf(IdempotencyConflictException.class);
	}

	/** A chain stand-in that answers what the test tells it to. */
	private BlockchainService serviceOn(ChainProvider stub) {
		return new BlockchainService(JdbcClient.create(dataSource), new TransactionTemplate(txManager), stub, 3);
	}

	private static ChainProvider stub(java.util.function.Function<List<MintItem>, List<MintView>> submit,
			java.util.function.Function<UUID, Optional<MintView>> find) {
		return new ChainProvider() {
			@Override
			public List<MintView> submitMints(List<MintItem> items, String requestKey) {
				return submit.apply(items);
			}

			@Override
			public Optional<MintView> findMint(String requestKey, UUID adcId) {
				return find.apply(adcId);
			}

			@Override
			public com.example.collectb.blockchain.model.ChainEventPage events(String cursor, int limit) {
				return new com.example.collectb.blockchain.model.ChainEventPage(List.of(), cursor);
			}
		};
	}

	@Test
	void aDefinitiveRefusalByTheChainIsStoredAsFailedSoTheAdcIsFree() {
		UUID adc = adc();
		BlockchainService service = serviceOn(stub(items -> {
			throw new BlockchainException("secret provider detail");
		}, id -> Optional.empty()));
		MintView view = service.submitMint(adc, WALLET, HASH, HASH, key());
		assertThat(view.state()).isEqualTo(MintState.FAILED);
		assertThat(view.failure()).isEqualTo(MintFailure.REJECTED);
		assertThat(stored(adc, "mint_state")).isEqualTo("FAILED");
		assertThat(mint(adc, key()).state()).as("the ADC can be minted under a new key").isEqualTo(MintState.SUBMITTED);
	}

	private static ChainProvider refusingAfter(Runnable before) {
		return stub(items -> {
			before.run();
			throw new BlockchainException("refused");
		}, id -> Optional.empty());
	}

	@Test
	void aRefusedResendOfAMintWhoseAnswerWasLostStaysPendingAndConfirms() {
		UUID adc = adc();
		String key = key();
		scenario.failAfterSubmitNext(1);
		assertThatThrownBy(() -> mint(adc, key)).isInstanceOf(BlockchainUnavailableException.class);
		BlockchainService service = serviceOn(refusingAfter(() -> {
		}));
		assertThatThrownBy(() -> service.submitMint(adc, WALLET, HASH, HASH, key))
				.isInstanceOf(BlockchainUnavailableException.class);
		assertThat(stored(adc, "mint_state")).as("the first send may have been minted").isEqualTo("SUBMITTED");
		assertThat(port.fenceMintKey(key, List.of(adc))).isFalse();
		sandbox().mine(3);
		assertThat(port.findMint(adc).orElseThrow().state()).isEqualTo(MintState.CONFIRMED);
	}

	@Test
	void aRefusedResendAfterAnOutageStaysPending() {
		UUID adc = adc();
		String key = key();
		scenario.failNext(1);
		assertThatThrownBy(() -> mint(adc, key)).isInstanceOf(BlockchainUnavailableException.class);
		BlockchainService service = serviceOn(refusingAfter(() -> {
		}));
		assertThatThrownBy(() -> service.submitMint(adc, WALLET, HASH, HASH, key))
				.as("an outage does not prove the first send never arrived")
				.isInstanceOf(BlockchainUnavailableException.class);
		assertThat(stored(adc, "mint_state")).isEqualTo("SUBMITTED");
	}

	@Test
	void aRefusalWhileAnotherSendOfTheKeyGoesThroughIsNotFinal() {
		UUID adc = adc();
		String key = key();
		BlockchainService service = serviceOn(refusingAfter(() -> mint(adc, key)));
		assertThatThrownBy(() -> service.submitMint(adc, WALLET, HASH, HASH, key))
				.isInstanceOf(BlockchainUnavailableException.class);
		assertThat(stored(adc, "mint_state")).isEqualTo("SUBMITTED");
		sandbox().mine(3);
		assertThat(port.findMint(adc).orElseThrow().state()).isEqualTo(MintState.CONFIRMED);
	}

	@Test
	void aRefusalWhileTheReconcilerResendsTheKeyIsNotFinal() {
		UUID adc = adc();
		String key = key();
		BlockchainService service = serviceOn(refusingAfter(() -> {
			jdbc.update("UPDATE blockchain_token SET updated_at = CURRENT_TIMESTAMP - interval '1 hour', "
					+ "created_at = CURRENT_TIMESTAMP - interval '2 hours' WHERE adc_id = ?", adc);
			reconciler.run("resend-" + key, 500, Duration.ofMinutes(1), Duration.ofDays(1));
			assertThat(chain.findMint(key, adc)).as("the reconciler sent it").isPresent();
		}));
		try {
			assertThatThrownBy(() -> service.submitMint(adc, WALLET, HASH, HASH, key))
					.isInstanceOf(BlockchainUnavailableException.class);
			assertThat(stored(adc, "mint_state")).isNotEqualTo("FAILED");
			sandbox().mine(3);
			assertThat(port.findMint(adc).orElseThrow().state()).isEqualTo(MintState.CONFIRMED);
		}
		finally {
			jdbc.update("DELETE FROM blockchain_cursor WHERE consumer = ?", "resend-" + key);
		}
	}

	@Test
	void aRefusedReconcilerResendLeavesTheMintPending() {
		UUID adc = adc();
		String key = key();
		scenario.failNext(1);
		assertThatThrownBy(() -> mint(adc, key)).isInstanceOf(BlockchainUnavailableException.class);
		jdbc.update("UPDATE blockchain_token SET updated_at = CURRENT_TIMESTAMP - interval '1 hour', "
				+ "created_at = CURRENT_TIMESTAMP - interval '2 hours' WHERE adc_id = ?", adc);
		ChainProvider refusing = refusingAfter(() -> {
		});
		try {
			new BlockchainReconciler(JdbcClient.create(dataSource), new TransactionTemplate(txManager), refusing,
					serviceOn(refusing)).run("resend-" + key, 500, Duration.ofMinutes(1), Duration.ofDays(1));
			assertThat(jdbc.queryForObject("SELECT send_count FROM blockchain_mint_request WHERE request_key = ?",
					Integer.class, key)).as("the reconciler's re-send is counted").isEqualTo(2);
			assertThat(stored(adc, "mint_state")).isEqualTo("SUBMITTED");
			BlockchainService service = serviceOn(refusing);
			assertThatThrownBy(() -> service.submitMint(adc, WALLET, HASH, HASH, key))
					.isInstanceOf(BlockchainUnavailableException.class);
			assertThat(stored(adc, "mint_state")).isEqualTo("SUBMITTED");
		}
		finally {
			jdbc.update("DELETE FROM blockchain_cursor WHERE consumer = ?", "resend-" + key);
		}
	}

	@Test
	void anUnexpectedProviderErrorIsUnavailableAndLeavesTheIntentPending() {
		UUID adc = adc();
		BlockchainService service = serviceOn(stub(items -> {
			throw new IllegalStateException("bug at \"http://provider\"");
		}, id -> Optional.empty()));
		assertThatThrownBy(() -> service.submitMint(adc, WALLET, HASH, HASH, key()))
				.isInstanceOf(BlockchainUnavailableException.class).hasMessageNotContaining("provider");
		assertThat(stored(adc, "mint_state")).isEqualTo("SUBMITTED");
	}

	@Test
	void anAnswerForAnotherAdcOrOfAnotherLengthIsNotApplied() {
		UUID adc = adc();
		MintView other = new MintView(UUID.randomUUID(), MintState.SUBMITTED, null, null, null, null, 0, 3, null);
		BlockchainService service = serviceOn(stub(items -> List.of(other), id -> Optional.of(other)));
		assertThatThrownBy(() -> service.submitMint(adc, WALLET, HASH, HASH, key())).isInstanceOf(BlockchainException.class);
		assertThat(stored(adc, "mint_state")).isEqualTo("SUBMITTED");
		assertThat(service.findMint(adc).orElseThrow().state()).as("the refresh ignores it").isEqualTo(MintState.SUBMITTED);
	}

	@Test
	void aStaleAnswerBehindTheRecordIsKeptOutAndIsNotAMismatch() {
		UUID adc = adc();
		mint(adc, key());
		sandbox().mine(1);
		MintView seen = port.findMint(adc).orElseThrow();
		assertThat(seen.state()).isEqualTo(MintState.CONFIRMING);
		MintView backToSubmitted = new MintView(adc, MintState.SUBMITTED, null, null, null, null, 0, 3, null);
		BlockchainService service = serviceOn(stub(items -> List.of(backToSubmitted), id -> Optional.of(backToSubmitted)));
		assertThat(service.findMint(adc).orElseThrow()).as("the stored record is kept").isEqualTo(seen);
		assertThat(stored(adc, "mismatch_code")).isNull();
		assertThat(stored(adc, "mint_tx_hash")).isEqualTo(seen.transactionHash().value());
	}

	@Test
	void theServiceRefusesToRunInsideATransaction() {
		UUID adc = adc();
		new TransactionTemplate(txManager).executeWithoutResult(status -> {
			assertThatThrownBy(() -> mint(adc, key())).isInstanceOf(IllegalStateException.class);
			assertThatThrownBy(() -> port.findMint(adc)).isInstanceOf(IllegalStateException.class);
		});
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_token WHERE adc_id = ?", Integer.class, adc)).isZero();
	}

	@Test
	void aRefusedMintIsStoredFailedAndFinal() {
		UUID adc = adc();
		scenario.rejecting(true);
		MintView refused = mint(adc, key());
		assertThat(refused.state()).isEqualTo(MintState.FAILED);
		assertThat(refused.failure()).isEqualTo(MintFailure.REJECTED);
		assertThat(stored(adc, "failure_code")).isEqualTo("REJECTED");
		scenario.rejecting(false);
		sandbox().mine(5);
		assertThat(port.findMint(adc).orElseThrow().state()).isEqualTo(MintState.FAILED);
		assertThat(mint(adc, key()).state()).as("a new key is a new attempt").isEqualTo(MintState.SUBMITTED);
	}

	@Test
	void aBatchIsOneRequestWithOrderedItemsAndOneTransaction() {
		List<MintItem> items = List.of(item(adc()), item(adc()), item(adc()));
		String key = key();
		MintBatchView submitted = port.submitMintBatch(new MintBatch(items), key);
		assertThat(submitted.items()).extracting(MintView::adcId).containsExactlyElementsOf(
				items.stream().map(MintItem::adcId).toList());
		assertThat(submitted.settled()).isFalse();
		assertThat(port.submitMintBatch(new MintBatch(items), key)).isEqualTo(submitted);
		sandbox().mine(3);
		MintBatchView done = port.findMintBatch(key).orElseThrow();
		assertThat(done.allConfirmed()).isTrue();
		assertThat(done.items()).extracting(view -> view.transactionHash().value()).containsOnly(
				done.items().get(0).transactionHash().value());
		assertThat(done.items()).extracting(MintView::logIndex).containsExactly(0, 1, 2);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_token WHERE request_key = ?", Integer.class, key))
				.isEqualTo(3);
		assertThat(port.findMintBatch("unknown-key")).isEmpty();
		String single = key();
		mint(adc(), single);
		assertThat(port.findMintBatch(single)).as("a single is not a batch").isEmpty();
		assertThatThrownBy(() -> port.submitMintBatch(new MintBatch(items.subList(0, 2)), key))
				.isInstanceOf(IdempotencyConflictException.class);
	}

	@Test
	void aReorgShowsAsRevertedWithoutChainReferencesAndComesBack() {
		UUID adc = adc();
		mint(adc, key());
		sandbox().mine(1);
		assertThat(port.findMint(adc).orElseThrow().state()).isEqualTo(MintState.CONFIRMING);
		sandbox().reorg(1);
		MintView reverted = port.findMint(adc).orElseThrow();
		assertThat(reverted.state()).isEqualTo(MintState.REVERTED);
		assertThat(stored(adc, "mint_tx_hash")).isNull();
		assertThat(stored(adc, "chain")).isNull();
		sandbox().mine(1);
		assertThat(port.findMint(adc).orElseThrow().state()).isEqualTo(MintState.CONFIRMING);
		sandbox().mine(2);
		assertThat(port.findMint(adc).orElseThrow().state()).isEqualTo(MintState.CONFIRMED);
	}

	@Test
	void aConfirmedMintIsNeverChangedByALaterReorg() {
		UUID adc = adc();
		mint(adc, key());
		sandbox().mine(3);
		MintView confirmed = port.findMint(adc).orElseThrow();
		assertThat(confirmed.state()).isEqualTo(MintState.CONFIRMED);
		sandbox().reorg(3);
		sandbox().mine(1);
		assertThat(port.findMint(adc).orElseThrow()).isEqualTo(confirmed);
	}

	@Test
	void concurrentSubmitsOfOneKeyStoreOneMintAndTheChainSeesOneTransaction() throws Exception {
		UUID adc = adc();
		String key = key();
		ExecutorService pool = Executors.newFixedThreadPool(8);
		try {
			List<Future<MintView>> results = new ArrayList<>();
			for (int i = 0; i < 16; i++) {
				Callable<MintView> call = () -> mint(adc, key);
				results.add(pool.submit(call));
			}
			for (Future<MintView> result : results) {
				assertThat(result.get().adcId()).isEqualTo(adc);
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_token WHERE adc_id = ?", Integer.class, adc))
				.isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_mint_request WHERE request_key = ?",
				Integer.class, key)).isEqualTo(1);
	}

	@Test
	void concurrentSubmitsForOneAdcUnderDifferentKeysEndWithOneLiveMint() throws Exception {
		UUID adc = adc();
		ExecutorService pool = Executors.newFixedThreadPool(8);
		try {
			List<Future<MintView>> results = new ArrayList<>();
			for (int i = 0; i < 8; i++) {
				String key = key();
				results.add(pool.submit(() -> mint(adc, key)));
			}
			for (Future<MintView> result : results) {
				assertThat(result.get().adcId()).isEqualTo(adc);
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_token WHERE adc_id = ?", Integer.class, adc))
				.isEqualTo(1);
	}

	@Test
	void theEventFeedPassesThroughAndRejectsABadLimit() {
		UUID adc = adc();
		mint(adc, key());
		sandbox().mine(1);
		assertThat(port.observedEvents("", 500).events()).anyMatch(event -> event.to().equals(WALLET));
		assertThatThrownBy(() -> port.observedEvents("", 0)).isInstanceOf(IllegalArgumentException.class);
	}
}
