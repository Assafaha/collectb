package com.example.collectb.blockchain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.blockchain.model.ChainEventState;
import com.example.collectb.blockchain.model.ChainEventType;
import com.example.collectb.blockchain.model.MintFailure;
import com.example.collectb.blockchain.model.MintState;

/** B-02: the blockchain tables, the "one live mint per ADC" and "one event per (tx, log)" rules, and no key material. */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.blockchain.reconciliation.enabled=false" })
@Import(PostgresTestcontainerConfiguration.class)
class BlockchainSchemaIT {

	private static final AtomicLong NEXT = new AtomicLong(7_000_000L);
	private static final String WALLET = "0x" + "ab".repeat(20);
	private static final String CONTRACT = "0x" + "12".repeat(20);
	private static final String HASH = "cd".repeat(32);

	@Autowired
	private JdbcTemplate jdbc;

	private UUID templateId;
	private UUID brandId;
	private UUID userId;
	private UUID collectorId;
	private final List<String> keys = new ArrayList<>();
	private final List<String> txs = new ArrayList<>();

	@BeforeEach
	void setUp() {
		var row = jdbc.queryForMap("""
				SELECT t.template_id, c.brand_id FROM collectible_template t
				JOIN collection c ON c.collection_id = t.collection_id ORDER BY t.template_id LIMIT 1
				""");
		templateId = (UUID) row.get("template_id");
		brandId = (UUID) row.get("brand_id");
		userId = UUID.randomUUID();
		collectorId = UUID.randomUUID();
		jdbc.update("INSERT INTO platform_user (user_id, email, display_name) VALUES (?, ?, 'Chain')", userId,
				"chain-" + userId + "@example.test");
		jdbc.update("INSERT INTO collector (collector_id, user_id, display_name) VALUES (?, ?, 'Chain')", collectorId,
				userId);
	}

	@AfterEach
	void cleanUp() {
		for (String tx : txs) {
			jdbc.update("DELETE FROM blockchain_event WHERE tx_hash = ?", tx);
		}
		jdbc.update("DELETE FROM blockchain_event WHERE token_id IN (SELECT token_id FROM blockchain_token "
				+ "WHERE adc_id IN (SELECT adc_id FROM adc WHERE initial_collector_id = ?))", collectorId);
		jdbc.update("DELETE FROM blockchain_token WHERE adc_id IN (SELECT adc_id FROM adc WHERE initial_collector_id = ?)",
				collectorId);
		for (String key : keys) {
			jdbc.update("DELETE FROM blockchain_mint_request WHERE request_key = ?", key);
		}
		jdbc.update("DELETE FROM blockchain_cursor WHERE consumer LIKE 'it-%'");
		jdbc.update("DELETE FROM adc WHERE initial_collector_id = ?", collectorId);
		jdbc.update("DELETE FROM collector WHERE collector_id = ?", collectorId);
		jdbc.update("DELETE FROM platform_user WHERE user_id = ?", userId);
	}

	private UUID adc() {
		return jdbc.queryForObject("INSERT INTO adc (template_id, brand_id, initial_collector_id, serial) "
				+ "VALUES (?, ?, ?, ?) RETURNING adc_id", UUID.class, templateId, brandId, collectorId,
				NEXT.getAndAdd(10));
	}

	private String key(String prefix) {
		String key = prefix + "-" + UUID.randomUUID();
		keys.add(key);
		return key;
	}

	private void request(String key, String kind, int items) {
		jdbc.update("INSERT INTO blockchain_mint_request (request_key, request_kind, item_count, fingerprint) "
				+ "VALUES (?, ?, ?, ?)", key, kind, items, HASH);
	}

	/** A SUBMITTED single mint under a new key. */
	private String submitted(UUID adc) {
		String key = key("issue");
		request(key, "SINGLE", 1);
		token(adc, key, "SINGLE", null, 1);
		return key;
	}

	private void token(UUID adc, String key, String kind, Integer position, int attempt) {
		jdbc.update("INSERT INTO blockchain_token (adc_id, attempt_no, request_key, request_kind, batch_position, "
				+ "mint_wallet_address, issuance_hash, passport_hash, required_confirmations) "
				+ "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 3)", adc, attempt, key, kind, position, WALLET, HASH, HASH);
	}

	private String tx() {
		String tx = "0x" + UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
		txs.add(tx);
		return tx;
	}

	private static String tokenNumber() {
		return String.valueOf(NEXT.getAndIncrement());
	}

	private void seen(UUID adc, String state, int confirmations, String tx, String number) {
		String key = key("seen");
		request(key, "SINGLE", 1);
		boolean minted = state.equals("CONFIRMED");
		jdbc.update("INSERT INTO blockchain_token (adc_id, request_key, request_kind, mint_wallet_address, "
				+ "issuance_hash, passport_hash, required_confirmations, mint_state, confirmations, chain, "
				+ "contract_address, token_number, mint_tx_hash, mint_block_number, mint_log_index, token_status, "
				+ "owner_wallet_address) VALUES (?, ?, 'SINGLE', ?, ?, ?, 3, ?, ?, 'polygon-amoy', ?, ?, ?, 10, 0, ?, ?)",
				adc, key, WALLET, HASH, HASH, state, confirmations, CONTRACT, number, tx,
				minted ? "MINTED" : "PENDING", minted ? WALLET : null);
	}

	private void event(String tx, int logIndex, String type, String from, String to, String state) {
		jdbc.update("INSERT INTO blockchain_event (tx_hash, log_index, block_number, event_type, chain, "
				+ "contract_address, token_number, from_address, to_address, event_state, confirmations) "
				+ "VALUES (?, ?, 10, ?, 'polygon-amoy', ?, ?, ?, ?, ?, 1)", tx, logIndex, type, CONTRACT, tokenNumber(),
				from, to, state);
	}

	@Test
	void aNewMintStartsSubmittedAndPending() {
		UUID adc = adc();
		submitted(adc);
		var row = jdbc.queryForMap("SELECT * FROM blockchain_token WHERE adc_id = ?", adc);
		assertThat(row.get("mint_state")).isEqualTo("SUBMITTED");
		assertThat(row.get("token_status")).isEqualTo("PENDING");
		assertThat(row.get("confirmations")).isEqualTo(0);
		assertThat(row.get("attempt_no")).isEqualTo(1);
		assertThat(row.get("mint_tx_hash")).isNull();
		assertThat(row.get("owner_wallet_address")).isNull();
	}

	@Test
	void everyPortEnumValueIsAcceptedAndAnythingElseRejected() {
		for (MintState state : MintState.values()) {
			UUID adc = adc();
			switch (state) {
				case SUBMITTED, REVERTED -> {
					String key = key("st");
					request(key, "SINGLE", 1);
					jdbc.update("INSERT INTO blockchain_token (adc_id, request_key, request_kind, mint_wallet_address, "
							+ "issuance_hash, passport_hash, required_confirmations, mint_state) "
							+ "VALUES (?, ?, 'SINGLE', ?, ?, ?, 3, ?)", adc, key, WALLET, HASH, HASH, state.name());
				}
				case CONFIRMING -> seen(adc, state.name(), 1, tx(), tokenNumber());
				case CONFIRMED -> seen(adc, state.name(), 3, tx(), tokenNumber());
				case FAILED -> {
					for (MintFailure failure : MintFailure.values()) {
						UUID other = adc();
						String key = key("fail");
						request(key, "SINGLE", 1);
						jdbc.update("INSERT INTO blockchain_token (adc_id, request_key, request_kind, "
								+ "mint_wallet_address, issuance_hash, passport_hash, required_confirmations, mint_state, "
								+ "failure_code) VALUES (?, ?, 'SINGLE', ?, ?, ?, 3, 'FAILED', ?)", other, key, WALLET,
								HASH, HASH, failure.name());
					}
				}
			}
		}
		UUID live = adc();
		submitted(live);
		assertThatThrownBy(() -> jdbc.update("UPDATE blockchain_token SET mint_state = 'BOGUS' WHERE adc_id = ?", live))
				.isInstanceOf(DataIntegrityViolationException.class);
		for (ChainEventType type : ChainEventType.values()) {
			String from = type == ChainEventType.MINT || type == ChainEventType.OTHER ? null : WALLET;
			String to = type == ChainEventType.BURN || type == ChainEventType.OTHER ? null : WALLET;
			jdbc.update("INSERT INTO blockchain_event (tx_hash, log_index, block_number, event_type, chain, "
					+ "contract_address, token_number, from_address, to_address, event_state, confirmations) "
					+ "VALUES (?, 0, 1, ?, 'polygon-amoy', ?, ?, ?, ?, 'CONFIRMING', 0)", tx(), type.name(), CONTRACT,
					tokenNumber(), from, to);
		}
		for (ChainEventState state : ChainEventState.values()) {
			event(tx(), 0, "MINT", null, WALLET, state.name());
		}
		String bogus = tx();
		assertThatThrownBy(() -> event(bogus, 0, "SWAP", null, WALLET, "CONFIRMED"))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> event(bogus, 0, "MINT", null, WALLET, "FAILED"))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void anAdcHasOneLiveMintAndAFailedOneMakesRoomForANewAttempt() {
		UUID adc = adc();
		submitted(adc);
		String second = key("second");
		request(second, "SINGLE", 1);
		assertThatThrownBy(() -> token(adc, second, "SINGLE", null, 2))
				.isInstanceOf(DataIntegrityViolationException.class);
		jdbc.update("UPDATE blockchain_token SET mint_state = 'FAILED', failure_code = 'EXPIRED' WHERE adc_id = ?", adc);
		token(adc, second, "SINGLE", null, 2);
		assertThatThrownBy(() -> {
			String third = key("third");
			request(third, "SINGLE", 1);
			jdbc.update("UPDATE blockchain_token SET mint_state = 'FAILED', failure_code = 'EXPIRED' WHERE adc_id = ?",
					adc);
			token(adc, third, "SINGLE", null, 2);
		}).as("an attempt number is used once per ADC").isInstanceOf(DataIntegrityViolationException.class);
		assertThat(jdbc.queryForObject("SELECT max(attempt_no) FROM blockchain_token WHERE adc_id = ?", Integer.class,
				adc)).isEqualTo(2);
	}

	@Test
	void oneKeyNamespaceCoversSingleAndBatchAndEachKeyHasOneFingerprint() {
		String key = key("ns");
		request(key, "SINGLE", 1);
		assertThatThrownBy(() -> request(key, "BATCH", 2)).as("a key is single or batch, not both")
				.isInstanceOf(DataIntegrityViolationException.class);
		UUID one = adc();
		token(one, key, "SINGLE", null, 1);
		UUID two = adc();
		assertThatThrownBy(() -> token(two, key, "SINGLE", null, 1)).as("a single key belongs to one ADC")
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> token(two, key, "BATCH", 0, 1)).as("the kind must match the request")
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> request(key("bad"), "SINGLE", 2)).as("a single is one item")
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> request(key("big"), "BATCH", 501)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO blockchain_mint_request (request_key, request_kind, "
				+ "item_count, fingerprint) VALUES (?, 'SINGLE', 1, 'ABC')", key("fp")))
						.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void aBatchSharesOneKeyItsItemsHaveOrderedPositionsAndAnAdcAppearsOnce() {
		String batch = key("pack");
		request(batch, "BATCH", 3);
		UUID one = adc();
		token(one, batch, "BATCH", 0, 1);
		token(adc(), batch, "BATCH", 1, 1);
		assertThatThrownBy(() -> token(adc(), batch, "BATCH", 1, 1)).as("position taken")
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> token(one, batch, "BATCH", 5, 2)).as("an ADC once per key")
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> token(adc(), batch, "BATCH", 500, 1)).as("at most 500 positions")
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> token(adc(), batch, "BATCH", null, 1)).as("a batch item has a position")
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> token(adc(), batch, "SINGLE", 2, 1)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> token(adc(), "no-such-request", "SINGLE", null, 1)).as("a request header first")
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void aTokenNeedsARealAdc() {
		String key = key("ghost");
		request(key, "SINGLE", 1);
		assertThatThrownBy(() -> token(UUID.randomUUID(), key, "SINGLE", null, 1))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void confirmationsFollowTheStateJustAsTheMintViewDoes() {
		assertThatThrownBy(() -> seen(adc(), "CONFIRMED", 2, tx(), tokenNumber())).as("fewer than N")
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> seen(adc(), "CONFIRMING", 0, tx(), tokenNumber())).as("confirming has some")
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> seen(adc(), "CONFIRMING", 3, tx(), tokenNumber())).as("N reached is confirmed")
				.isInstanceOf(DataIntegrityViolationException.class);
		String key = key("nt");
		request(key, "SINGLE", 1);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO blockchain_token (adc_id, request_key, request_kind, "
				+ "mint_wallet_address, issuance_hash, passport_hash, required_confirmations, mint_state, confirmations) "
				+ "VALUES (?, ?, 'SINGLE', ?, ?, ?, 3, 'CONFIRMED', 3)", adc(), key, WALLET, HASH, HASH))
						.as("no transaction").isInstanceOf(DataIntegrityViolationException.class);
		String key2 = key("un");
		request(key2, "SINGLE", 1);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO blockchain_token (adc_id, request_key, request_kind, "
				+ "mint_wallet_address, issuance_hash, passport_hash, required_confirmations, confirmations) "
				+ "VALUES (?, ?, 'SINGLE', ?, ?, ?, 3, 1)", adc(), key2, WALLET, HASH, HASH))
						.as("an unseen mint has no confirmations").isInstanceOf(DataIntegrityViolationException.class);
		seen(adc(), "CONFIRMED", 3, tx(), tokenNumber());
	}

	@Test
	void aTokenIsMintedOnlyOnceConfirmedAndThenHasAnOwnerMirror() {
		UUID adc = adc();
		submitted(adc);
		assertThatThrownBy(() -> jdbc.update("UPDATE blockchain_token SET token_status = 'MINTED' WHERE adc_id = ?", adc))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("UPDATE blockchain_token SET owner_wallet_address = ? WHERE adc_id = ?",
				WALLET, adc)).as("no owner mirror before the mint").isInstanceOf(DataIntegrityViolationException.class);
		UUID done = adc();
		seen(done, "CONFIRMED", 3, tx(), tokenNumber());
		String newOwner = "0x" + "ee".repeat(20);
		jdbc.update("UPDATE blockchain_token SET owner_wallet_address = ? WHERE adc_id = ?", newOwner, done);
		assertThat(jdbc.queryForObject("SELECT mint_wallet_address FROM blockchain_token WHERE adc_id = ?", String.class,
				done)).as("the recipient at mint is kept").isEqualTo(WALLET);
	}

	@Test
	void aFailureCodeGoesWithFailedAndOnlyWithIt() {
		UUID adc = adc();
		submitted(adc);
		assertThatThrownBy(() -> jdbc.update("UPDATE blockchain_token SET mint_state = 'FAILED' WHERE adc_id = ?", adc))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("UPDATE blockchain_token SET failure_code = 'REJECTED' WHERE adc_id = ?",
				adc)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("UPDATE blockchain_token SET mint_state = 'FAILED', failure_code = 'oops' "
				+ "WHERE adc_id = ?", adc)).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void aMismatchIsFlaggedWithItsTimeAndNeverChangesTheState() {
		UUID adc = adc();
		seen(adc, "CONFIRMED", 3, tx(), tokenNumber());
		assertThatThrownBy(() -> jdbc.update("UPDATE blockchain_token SET mismatch_code = 'OWNER_DIFFERS' "
				+ "WHERE adc_id = ?", adc)).isInstanceOf(DataIntegrityViolationException.class);
		jdbc.update("UPDATE blockchain_token SET mismatch_code = 'OWNER_DIFFERS', mismatch_at = now() WHERE adc_id = ?",
				adc);
		assertThat(jdbc.queryForObject("SELECT mint_state FROM blockchain_token WHERE adc_id = ?", String.class, adc))
				.isEqualTo("CONFIRMED");
		assertThatThrownBy(() -> jdbc.update("UPDATE blockchain_token SET mismatch_code = 'bad code' WHERE adc_id = ?",
				adc)).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void aChainTokenAndAMintEventBelongToOneToken() {
		String tx = tx();
		String number = tokenNumber();
		seen(adc(), "CONFIRMING", 1, tx, number);
		assertThatThrownBy(() -> seen(adc(), "CONFIRMING", 1, tx(), number))
				.as("same chain, contract and token number").isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> seen(adc(), "CONFIRMING", 1, tx, tokenNumber()))
				.as("same transaction and log index").isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void aFailedMintStillHoldsItsChainReferencesSoTheyAreNotReused() {
		UUID adc = adc();
		String tx = tx();
		String number = tokenNumber();
		seen(adc, "CONFIRMING", 1, tx, number);
		jdbc.update("UPDATE blockchain_token SET mint_state = 'FAILED', failure_code = 'UNKNOWN', confirmations = 0 "
				+ "WHERE adc_id = ?", adc);
		assertThatThrownBy(() -> seen(adc(), "CONFIRMING", 1, tx, tokenNumber()))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void chainReferencesAreAllOrNothingAndLookLikeTheirKind() {
		String key = key("p1");
		request(key, "SINGLE", 1);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO blockchain_token (adc_id, request_key, request_kind, "
				+ "mint_wallet_address, issuance_hash, passport_hash, required_confirmations, chain) "
				+ "VALUES (?, ?, 'SINGLE', ?, ?, ?, 3, 'polygon-amoy')", adc(), key, WALLET, HASH, HASH))
						.as("a chain without the rest").isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> seen(adc(), "CONFIRMING", 1, "0x12", tokenNumber())).as("short transaction hash")
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> seen(adc(), "CONFIRMING", 1, tx(), "007")).as("leading zeros")
				.isInstanceOf(DataIntegrityViolationException.class);
		String key2 = key("p4");
		request(key2, "SINGLE", 1);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO blockchain_token (adc_id, request_key, request_kind, "
				+ "mint_wallet_address, issuance_hash, passport_hash, required_confirmations) "
				+ "VALUES (?, ?, 'SINGLE', ?, ?, ?, 3)", adc(), key2, "0x" + "ab".repeat(32), HASH, HASH))
						.as("a 32-byte value is not an address").isInstanceOf(DataIntegrityViolationException.class);
		String key3 = key("p5");
		request(key3, "SINGLE", 1);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO blockchain_token (adc_id, request_key, request_kind, "
				+ "mint_wallet_address, issuance_hash, passport_hash, required_confirmations) "
				+ "VALUES (?, ?, 'SINGLE', ?, ?, ?, 3)", adc(), key3, WALLET, "CD".repeat(32), HASH))
						.as("hashes are lower case").isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void anEventIsUniqueOnTransactionHashAndLogIndexAndRedeliveryIsAnUpsert() {
		String tx = tx();
		event(tx, 0, "MINT", null, WALLET, "CONFIRMING");
		event(tx, 1, "TRANSFER", "0x" + "ef".repeat(20), WALLET, "CONFIRMING"); // another log of the same transaction
		assertThatThrownBy(() -> event(tx, 0, "MINT", null, WALLET, "CONFIRMED"))
				.isInstanceOf(DataIntegrityViolationException.class);
		jdbc.update("INSERT INTO blockchain_event (tx_hash, log_index, block_number, event_type, chain, "
				+ "contract_address, token_number, to_address, event_state, confirmations) "
				+ "VALUES (?, 0, 11, 'MINT', 'polygon-amoy', ?, ?, ?, 'CONFIRMED', 3) "
				+ "ON CONFLICT (tx_hash, log_index) DO UPDATE SET event_state = EXCLUDED.event_state, "
				+ "confirmations = GREATEST(blockchain_event.confirmations, EXCLUDED.confirmations), "
				+ "block_number = EXCLUDED.block_number, delivery_count = blockchain_event.delivery_count + 1",
				tx, CONTRACT, tokenNumber(), WALLET);
		var row = jdbc.queryForMap("SELECT * FROM blockchain_event WHERE tx_hash = ? AND log_index = 0", tx);
		assertThat(row.get("event_state")).isEqualTo("CONFIRMED");
		assertThat(row.get("delivery_count")).isEqualTo(2);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_event WHERE tx_hash = ?", Integer.class, tx))
				.isEqualTo(2);
	}

	@Test
	void eventAddressesStatesAndDispositionsFollowThePort() {
		assertThatThrownBy(() -> event(tx(), 0, "MINT", WALLET, WALLET, "CONFIRMED")).as("a mint has no sender")
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> event(tx(), 0, "BURN", WALLET, WALLET, "CONFIRMED")).as("a burn has no recipient")
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> event(tx(), 0, "TRANSFER", null, WALLET, "CONFIRMED")).as("a transfer has both")
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> event("0x12", 0, "MINT", null, WALLET, "CONFIRMED"))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO blockchain_event (tx_hash, log_index, block_number, "
				+ "event_type, event_state, confirmations) VALUES (?, 0, 1, 'OTHER', 'CONFIRMED', 0)", tx()))
						.as("confirmed means confirmations").isInstanceOf(DataIntegrityViolationException.class);
		jdbc.update("INSERT INTO blockchain_event (tx_hash, log_index, block_number, event_type, event_state, "
				+ "confirmations, disposition) VALUES (?, 0, 1, 'OTHER', 'CONFIRMED', 5, 'IGNORED')", tx());
		assertThatThrownBy(() -> jdbc.update("INSERT INTO blockchain_event (tx_hash, log_index, block_number, "
				+ "event_type, event_state, to_address) VALUES (?, 0, 1, 'MINT', 'CONFIRMED', ?)", tx(), WALLET))
						.as("a mint names its token").isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO blockchain_event (tx_hash, log_index, block_number, "
				+ "event_type, event_state, disposition) VALUES (?, 0, 1, 'OTHER', 'CONFIRMING', 'MATCHED')", tx()))
						.as("matched needs a token").isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO blockchain_event (tx_hash, log_index, block_number, "
				+ "event_type, event_state, disposition) VALUES (?, 0, 1, 'OTHER', 'CONFIRMING', 'DONE')", tx()))
						.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void anEventCanPointAtTheTokenItProvesAndThatTokenIsProtected() {
		UUID adc = adc();
		String tx = tx();
		seen(adc, "CONFIRMING", 1, tx, tokenNumber());
		UUID token = jdbc.queryForObject("SELECT token_id FROM blockchain_token WHERE adc_id = ?", UUID.class, adc);
		event(tx, 0, "MINT", null, WALLET, "CONFIRMING");
		jdbc.update("UPDATE blockchain_event SET token_id = ?, disposition = 'MATCHED' WHERE tx_hash = ?", token, tx);
		assertThatThrownBy(() -> jdbc.update("UPDATE blockchain_event SET token_id = ? WHERE tx_hash = ?",
				UUID.randomUUID(), tx)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("DELETE FROM blockchain_token WHERE token_id = ?", token))
				.as("a token with events cannot be deleted").isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void aConsumerKeepsOneCursorOfAtMost200Characters() {
		jdbc.update("INSERT INTO blockchain_cursor (consumer, cursor_value) VALUES ('it-reconciler', 'abc')");
		assertThatThrownBy(() -> jdbc.update("INSERT INTO blockchain_cursor (consumer, cursor_value) "
				+ "VALUES ('it-reconciler', 'def')")).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO blockchain_cursor (consumer, cursor_value) VALUES ('it-long', ?)",
				"x".repeat(201))).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO blockchain_cursor (consumer, cursor_value) "
				+ "VALUES ('Bad Name', 'x')")).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void noColumnCanCarryKeyMaterialOrPersonalData() {
		List<String> columns = jdbc.queryForList("SELECT table_name || '.' || column_name FROM information_schema.columns "
				+ "WHERE table_schema = current_schema() AND table_name IN ('blockchain_mint_request', "
				+ "'blockchain_token', 'blockchain_event', 'blockchain_cursor')", String.class);
		assertThat(columns).contains("blockchain_token.mint_wallet_address", "blockchain_token.mint_tx_hash",
				"blockchain_event.tx_hash", "blockchain_cursor.cursor_value");
		assertThat(columns).noneMatch(c -> c.toLowerCase(Locale.ROOT)
				.matches(".*(secret|private|seed|mnemonic|passphrase|password|credential|share|signing|salt|email|name_|phone).*"));
		assertThat(Arrays.asList("blockchain_token", "blockchain_event")).allSatisfy(table -> assertThat(columns)
				.noneMatch(c -> c.equals(table + ".key")));
	}
}
