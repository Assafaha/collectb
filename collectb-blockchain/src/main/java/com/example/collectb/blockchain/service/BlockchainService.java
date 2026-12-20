package com.example.collectb.blockchain.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.example.collectb.blockchain.model.ChainEventPage;
import com.example.collectb.blockchain.model.MintBatch;
import com.example.collectb.blockchain.model.MintBatchView;
import com.example.collectb.blockchain.model.MintFailure;
import com.example.collectb.blockchain.model.MintItem;
import com.example.collectb.blockchain.model.MintState;
import com.example.collectb.blockchain.model.MintView;
import com.example.collectb.blockchain.model.ProofHash;
import com.example.collectb.blockchain.model.TokenRef;
import com.example.collectb.blockchain.model.TransactionHash;
import com.example.collectb.blockchain.model.BurnView;
import com.example.collectb.blockchain.model.TransferView;
import com.example.collectb.blockchain.model.WalletAddress;
import com.example.collectb.blockchain.provider.ChainProvider;

/**
 * The blockchain context's implementation of {@link BlockchainPort} (B-04): it keeps the platform's record of every
 * mint in the blockchain tables and drives a {@link ChainProvider}.
 *
 * <p>A submit follows the order of the custody service. A short transaction registers the request key with a
 * fingerprint of its content and stores one {@code blockchain_token} row per item in state SUBMITTED, before anything
 * is sent to the chain. The chain is called with no transaction open, keyed by the caller's idempotency key, so a
 * repeat reaches the same result there too. A second short transaction records the answer. A crash, or an answer that
 * never arrives, therefore leaves a SUBMITTED row (a pending record, which is what reconciliation, B-05, works from)
 * and the same key drives it to its end; nothing is lost and nothing is minted twice. An answer is applied only if it
 * is a move {@link MintState#canMoveTo} allows, and a final row is never changed.
 *
 * <p>The idempotency key is one namespace for single and batch submits. At most one live (not FAILED) mint exists per
 * ADC: a single submit for an ADC that has one under another key returns that mint and submits nothing, a batch
 * containing such an ADC is refused with a {@link MintInFlightException}. A definitive refusal of the only send of a key is stored as a FAILED mint (REJECTED). A refusal of a re-send is not, because the earlier send may have been minted: its rows stay open. A row that is still SUBMITTED is one whose call or answer was lost, or whose re-send was refused. {@code findMint} and {@code findMintBatch} refresh a mint that is not final from
 * the chain, and fall back to the stored record when the chain cannot be reached. Callers derive idempotency keys on
 * the server, never from client input, and decide which ADCs may be minted and to which wallet: this service trusts
 * its caller, as the custody service does.
 */
public class BlockchainService implements BlockchainPort {

	public static final int MAX_KEY_LENGTH = 200;

	private static final Logger log = LoggerFactory.getLogger(BlockchainService.class);

	record TokenRow(UUID tokenId, UUID adcId, String requestKey, String requestKind, String mintWallet,
			MintState state, String chain, String contract, String tokenNumber, String txHash, Long block,
			Integer logIndex, int confirmations, int required, String failure) {

		MintView toView() {
			TokenRef token = tokenNumber == null ? null : new TokenRef(chain, new WalletAddress(contract), tokenNumber);
			return new MintView(adcId, state, txHash == null ? null : new TransactionHash(txHash), token, block,
					logIndex, confirmations, required, failure == null ? null : MintFailure.valueOf(failure));
		}
	}

	/** What the registering transaction found: the rows of the request, or an existing mint to return instead. */
	private record Registered(List<TokenRow> rows, MintView existingForAdc) {
	}

	static final String TOKEN_SELECT = """
			SELECT t.token_id, t.adc_id, t.request_key, t.request_kind, t.mint_wallet_address, t.mint_state, t.chain,
			       t.contract_address, t.token_number, t.mint_tx_hash, t.mint_block_number, t.mint_log_index,
			       t.confirmations, t.required_confirmations, t.failure_code
			FROM blockchain_token t
			""";

	private final JdbcClient jdbc;
	private final TransactionOperations tx;
	private final ChainProvider provider;
	private final int requiredConfirmations;
	private final BlockchainTransfers transfers;
	private final BlockchainBurns burns;

	/**
	 * @param requiredConfirmations N of decision D-03, stored with a new mint until the chain's own answer says
	 *        otherwise (at least 1)
	 */
	public BlockchainService(JdbcClient jdbc, TransactionOperations tx, ChainProvider provider,
			int requiredConfirmations) {
		this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
		this.tx = Objects.requireNonNull(tx, "tx");
		this.provider = Objects.requireNonNull(provider, "provider");
		if (requiredConfirmations < 1) {
			throw new IllegalArgumentException("at least one confirmation is required");
		}
		this.requiredConfirmations = requiredConfirmations;
		this.transfers = new BlockchainTransfers(jdbc, tx, provider, requiredConfirmations);
		this.burns = new BlockchainBurns(jdbc, tx, provider, requiredConfirmations);
	}

	@Override
	public BurnView submitBurn(Collection<UUID> adcIds, String idempotencyKey) {
		notInTransaction();
		return burns.submit(adcIds, key(idempotencyKey));
	}

	@Override
	public Optional<BurnView> findBurn(String idempotencyKey) {
		notInTransaction();
		return burns.find(key(idempotencyKey));
	}

	@Override
	public TransferView submitTransfer(Collection<UUID> adcIds, WalletAddress to, String idempotencyKey) {
		notInTransaction();
		return transfers.submit(adcIds, to, key(idempotencyKey));
	}

	@Override
	public Optional<TransferView> findTransfer(String idempotencyKey) {
		notInTransaction();
		return transfers.find(key(idempotencyKey));
	}

	@Override
	public MintView submitMint(UUID adcId, WalletAddress wallet, ProofHash issuanceHash, ProofHash passportHash,
			String idempotencyKey) {
		MintItem item = new MintItem(adcId, wallet, issuanceHash, passportHash);
		return submit(List.of(item), key(idempotencyKey), "SINGLE").get(0);
	}

	@Override
	public MintBatchView submitMintBatch(MintBatch batch, String idempotencyKey) {
		Objects.requireNonNull(batch, "batch");
		String key = key(idempotencyKey);
		return new MintBatchView(key, submit(batch.items(), key, "BATCH"));
	}

	@Override
	public Optional<MintView> findMint(UUID adcId) {
		notInTransaction();
		Objects.requireNonNull(adcId, "adcId");
		return jdbc.sql(TOKEN_SELECT + " WHERE t.adc_id = :adc ORDER BY t.attempt_no DESC LIMIT 1").param("adc", adcId)
				.query(this::row).optional().map(row -> refresh(row).toView());
	}

	@Override
	public Optional<MintBatchView> findMintBatch(String idempotencyKey) {
		notInTransaction();
		String key = key(idempotencyKey);
		List<TokenRow> rows = rowsOfRequest(key);
		if (rows.isEmpty() || !rows.get(0).requestKind().equals("BATCH")) {
			return Optional.empty();
		}
		return Optional.of(new MintBatchView(key, rows.stream().map(row -> refresh(row).toView()).toList()));
	}

	@Override
	public boolean fenceMintKey(String idempotencyKey, Collection<UUID> adcIds) {
		notInTransaction();
		String key = key(idempotencyKey);
		if (adcIds == null || adcIds.isEmpty()) {
			throw new IllegalArgumentException("a fence names the ADCs it is for");
		}
		// checked before the fence is placed, so a refused fence leaves no trace
		if (jdbc.sql("SELECT count(*) FROM blockchain_token WHERE adc_id IN (:adcs) AND mint_state <> 'FAILED'")
				.param("adcs", adcIds).query(Long.class).single() > 0) {
			return false;
		}
		// the primary key decides: an uncommitted registration makes this insert wait for its outcome
		int inserted = jdbc.sql("""
				INSERT INTO blockchain_mint_request (request_key, request_kind, item_count, fingerprint)
				VALUES (:key, 'FENCED', 0, repeat('0', 64)) ON CONFLICT (request_key) DO NOTHING
				""").param("key", key).update();
		return inserted == 1 || isMintKeyFenced(key);
	}

	@Override
	public boolean isMintKeyFenced(String idempotencyKey) {
		return jdbc.sql("SELECT request_kind FROM blockchain_mint_request WHERE request_key = :key")
				.param("key", key(idempotencyKey)).query(String.class).optional().map("FENCED"::equals).orElse(false);
	}

	/**
	 * Passes the chain's event feed through. Persisting and reconciling events against the records is B-05; until
	 * then nothing is stored here.
	 */
	@Override
	public ChainEventPage observedEvents(String cursor, int limit) {
		Objects.requireNonNull(cursor, "cursor");
		if (limit < 1 || limit > 500) {
			throw new IllegalArgumentException("limit must be between 1 and 500");
		}
		return call(() -> provider.events(cursor, limit));
	}

	// ---- submit ----

	private List<MintView> submit(List<MintItem> items, String key, String kind) {
		notInTransaction();
		String fingerprint = fingerprint(kind, items);
		Registered registered = null;
		for (int attempt = 1; registered == null; attempt++) {
			try {
				registered = Objects.requireNonNull(tx.execute(status -> register(items, key, kind, fingerprint)));
			}
			catch (DataIntegrityViolationException e) {
				// a concurrent submit for one of the ADCs won; look again, now it is visible
				if (attempt >= 3) {
					throw new BlockchainUnavailableException("The mint could not be stored; retry with the same key");
				}
			}
		}
		if (registered.existingForAdc() != null) {
			return List.of(registered.existingForAdc());
		}
		List<TokenRow> rows = registered.rows();
		if (rows.stream().allMatch(row -> row.state().isFinal())) {
			return rows.stream().map(TokenRow::toView).toList();
		}
		if (!claimSend(key)) {
			// another call brought the request to its end since we read it: nothing is left to send
			return rowsOfRequest(key).stream().map(TokenRow::toView).toList();
		}
		List<MintView> answer;
		try {
			answer = call(() -> provider.submitMints(items, key));
		}
		catch (BlockchainUnavailableException | IdempotencyConflictException e) {
			throw e;
		}
		catch (BlockchainException e) {
			return recordRefusal(key);
		}
		List<MintView> recorded = answer;
		try {
			return Objects.requireNonNull(tx.execute(status -> record(rows, recorded)));
		}
		catch (DataIntegrityViolationException e) {
			throw new BlockchainUnavailableException("The answer could not be stored; retry with the same key");
		}
	}

	/**
	 * Counts a send of the key, committed before the chain is called. Every path that calls
	 * {@link ChainProvider#submitMints} claims first. False when no mint of the key is open any more: nothing may be
	 * sent then, because a key recorded as FAILED must never reach the chain again.
	 */
	boolean claimSend(String key) {
		return Boolean.TRUE.equals(tx.execute(status -> {
			lockRequest(key);
			if (rowsOfRequest(key).stream().allMatch(row -> row.state().isFinal())) {
				return false;
			}
			jdbc.sql("UPDATE blockchain_mint_request SET send_count = send_count + 1 WHERE request_key = :key")
					.param("key", key).update();
			return true;
		}));
	}

	/**
	 * A refusal says the chain did not take this send. That settles the mint only if this was the only send of the
	 * key: an earlier one whose answer was lost, or a concurrent one, may have been taken. Then the rows stay open, for
	 * reconciliation to find the mint or for a person to look at.
	 */
	private List<MintView> recordRefusal(String key) {
		List<MintView> recorded = tx.execute(status -> {
			int sends = lockRequest(key);
			// locked before their state is judged: a refresh or reconciliation moves them without the request lock
			jdbc.sql("SELECT 1 FROM blockchain_token WHERE request_key = :key FOR UPDATE").param("key", key)
					.query(Integer.class).list();
			List<TokenRow> rows = rowsOfRequest(key);
			if (sends != 1 || !rows.stream().allMatch(row -> row.state() == MintState.SUBMITTED)) {
				return null;
			}
			return record(rows, rows.stream().map(row -> new MintView(row.adcId(), MintState.FAILED, null, null, null,
					null, 0, row.required(), MintFailure.REJECTED)).toList());
		});
		if (recorded == null) {
			log.error("mint_resend_refused request_key={}: the chain refused a send that was not the only one", key);
			throw new BlockchainUnavailableException(
					"The chain refused a repeat of the request; whether an earlier send was minted is not known");
		}
		return recorded;
	}

	/** Locks the request row, which serializes send counting against recording a refusal; returns the send count. */
	private int lockRequest(String key) {
		return jdbc.sql("SELECT send_count FROM blockchain_mint_request WHERE request_key = :key FOR NO KEY UPDATE")
				.param("key", key).query(Integer.class).single();
	}

	/** One transaction: the request, then its rows in state SUBMITTED; a repeat finds them and changes nothing. */
	private Registered register(List<MintItem> items, String key, String kind, String fingerprint) {
		List<TokenRow> existing = existingRequest(key, kind, fingerprint);
		if (existing != null) {
			return new Registered(existing, null);
		}
		List<UUID> adcs = items.stream().map(MintItem::adcId).toList();
		List<TokenRow> live = jdbc.sql(TOKEN_SELECT + " WHERE t.adc_id IN (:adcs) AND t.mint_state <> 'FAILED'")
				.param("adcs", adcs).query(this::row).list();
		if (!live.isEmpty()) {
			if (kind.equals("SINGLE")) {
				return new Registered(List.of(), live.get(0).toView());
			}
			throw new MintInFlightException(live.stream().map(TokenRow::adcId).toList());
		}
		int inserted = jdbc.sql("""
				INSERT INTO blockchain_mint_request (request_key, request_kind, item_count, fingerprint)
				VALUES (:key, :kind, :count, :fingerprint) ON CONFLICT (request_key) DO NOTHING
				""").param("key", key).param("kind", kind).param("count", items.size()).param("fingerprint", fingerprint)
				.update();
		if (inserted == 0) {
			return new Registered(Objects.requireNonNull(existingRequest(key, kind, fingerprint)), null);
		}
		for (int i = 0; i < items.size(); i++) {
			MintItem item = items.get(i);
			jdbc.sql("""
					INSERT INTO blockchain_token (adc_id, attempt_no, request_key, request_kind, batch_position,
					       mint_wallet_address, issuance_hash, passport_hash, required_confirmations)
					VALUES (:adc, (SELECT coalesce(max(attempt_no), 0) + 1 FROM blockchain_token WHERE adc_id = :adc),
					        :key, :kind, :position, :wallet, :issuance, :passport, :required)
					""").param("adc", item.adcId()).param("key", key).param("kind", kind)
					.param("position", kind.equals("BATCH") ? i : null).param("wallet", item.wallet().value())
					.param("issuance", item.issuanceHash().hex()).param("passport", item.passportHash().hex())
					.param("required", requiredConfirmations).update();
		}
		return new Registered(rowsOfRequest(key), null);
	}

	/** One transaction: apply what the chain said to the rows, in the order of the items. */
	private List<MintView> record(List<TokenRow> rows, List<MintView> answer) {
		if (answer.size() != rows.size()) {
			throw new BlockchainException("The chain answered with another number of mints");
		}
		for (int i = 0; i < rows.size(); i++) {
			if (!answer.get(i).adcId().equals(rows.get(i).adcId())) {
				throw new BlockchainException("The chain answered for another ADC");
			}
		}
		List<MintView> result = new ArrayList<>();
		for (int i = 0; i < rows.size(); i++) {
			result.add(apply(rows.get(i).tokenId(), answer.get(i)).toView());
		}
		return result;
	}

	private TokenRow refresh(TokenRow row) {
		if (row.state().isFinal()) {
			return row;
		}
		try {
			Optional<MintView> answer = provider.findMint(row.requestKey(), row.adcId());
			if (answer.isPresent() && answer.get().adcId().equals(row.adcId())) {
				return tx.execute(status -> apply(row.tokenId(), answer.get()));
			}
		}
		catch (BlockchainException | DataIntegrityViolationException e) {
			// the chain cannot be reached or does not know it: the stored record is what we have
		}
		return row;
	}

	/** Locks the row and applies the chain's view if it is a move the lifecycle allows; returns the row as it is. */
	TokenRow apply(UUID tokenId, MintView view) {
		TokenRow row = jdbc.sql(TOKEN_SELECT + " WHERE t.token_id = :id FOR UPDATE OF t").param("id", tokenId)
				.query(this::row).single();
		if (row.state().isFinal()) {
			return row;
		}
		if (row.state() != view.state() && view.state().canMoveTo(row.state()) && !row.state().canMoveTo(view.state())) {
			return row; // the answer is behind the record (a stale read): nothing to apply, nothing wrong
		}
		if (row.tokenNumber() != null && view.token() != null && !(row.chain().equals(view.token().chain())
				&& row.contract().equals(view.token().contract().value())
				&& row.tokenNumber().equals(view.token().tokenId()))) {
			jdbc.sql("UPDATE blockchain_token SET mismatch_code = 'TOKEN_REFS_CHANGED', mismatch_at = CURRENT_TIMESTAMP, "
					+ "version = version + 1 WHERE token_id = :id AND mismatch_code IS NULL").param("id", tokenId).update();
			return row; // the chain names another token for this mint: flagged, not rewritten
		}
		if (row.state() != view.state() && !row.state().canMoveTo(view.state())) {
			// the chain says something the lifecycle forbids: flag it for reconciliation, never apply it silently
			jdbc.sql("UPDATE blockchain_token SET mismatch_code = 'ILLEGAL_MOVE', mismatch_at = CURRENT_TIMESTAMP, "
					+ "version = version + 1 WHERE token_id = :id AND mismatch_code IS NULL").param("id", tokenId).update();
			return row;
		}
		if (row.state() == view.state() && view.confirmations() < row.confirmations()) {
			return row; // a slower, older answer
		}
		boolean seen = view.transactionHash() != null && view.token() != null && view.blockNumber() != null
				&& view.logIndex() != null;
		TokenRef token = view.token();
		jdbc.sql("""
				UPDATE blockchain_token SET mint_state = :state, token_status = :status, owner_wallet_address = :owner,
				       failure_code = :failure, confirmations = :confirmations, required_confirmations = :required,
				       chain = :chain, contract_address = :contract, token_number = :number, mint_tx_hash = :tx,
				       mint_block_number = :block, mint_log_index = :log, version = version + 1,
				       last_reconciled_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP
				WHERE token_id = :id
				""").param("state", view.state().name())
				.param("status", view.state() == MintState.CONFIRMED ? "MINTED" : "PENDING")
				.param("owner", view.state() == MintState.CONFIRMED ? row.mintWallet() : null)
				.param("failure", view.failure() == null ? null : view.failure().name())
				.param("confirmations", view.confirmations()).param("required", view.requiredConfirmations())
				.param("chain", seen ? token.chain() : null).param("contract", seen ? token.contract().value() : null)
				.param("number", seen ? token.tokenId() : null).param("tx", seen ? view.transactionHash().value() : null)
				.param("block", seen ? view.blockNumber() : null).param("log", seen ? view.logIndex() : null)
				.param("id", tokenId).update();
		return jdbc.sql(TOKEN_SELECT + " WHERE t.token_id = :id").param("id", tokenId).query(this::row).single();
	}

	// ---- helpers ----

	/** The rows of an earlier request under the key, or null when the key is new; other content is a conflict. */
	private List<TokenRow> existingRequest(String key, String kind, String fingerprint) {
		var stored = jdbc.sql("SELECT request_kind, fingerprint FROM blockchain_mint_request WHERE request_key = :key")
				.param("key", key).query((rs, n) -> List.of(rs.getString(1), rs.getString(2))).optional();
		if (stored.isEmpty()) {
			return null;
		}
		if (stored.get().get(0).equals("FENCED")) {
			throw new MintKeyFencedException();
		}
		if (!stored.get().get(0).equals(kind) || !stored.get().get(1).equals(fingerprint)) {
			throw new IdempotencyConflictException("The key was already used with other content");
		}
		return rowsOfRequest(key);
	}

	private static void notInTransaction() {
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("Do not call the blockchain port inside a transaction");
		}
	}

	private List<TokenRow> rowsOfRequest(String key) {
		return jdbc.sql(TOKEN_SELECT + " WHERE t.request_key = :key ORDER BY t.batch_position NULLS FIRST, t.adc_id")
				.param("key", key).query(this::row).list();
	}

	TokenRow row(java.sql.ResultSet rs, int rowNumber) throws java.sql.SQLException {
		return new TokenRow(rs.getObject("token_id", UUID.class), rs.getObject("adc_id", UUID.class),
				rs.getString("request_key"), rs.getString("request_kind"), rs.getString("mint_wallet_address"),
				MintState.valueOf(rs.getString("mint_state")), rs.getString("chain"), rs.getString("contract_address"),
				rs.getString("token_number"), rs.getString("mint_tx_hash"), (Long) rs.getObject("mint_block_number"),
				(Integer) rs.getObject("mint_log_index"), rs.getInt("confirmations"),
				rs.getInt("required_confirmations"), rs.getString("failure_code"));
	}

	/** Provider failures keep their kind but never carry the provider's own message across the port. */
	private static <T> T call(java.util.function.Supplier<T> action) {
		try {
			return action.get();
		}
		catch (IdempotencyConflictException e) {
			throw new IdempotencyConflictException("The key was already used with other content");
		}
		catch (BlockchainUnavailableException e) {
			throw new BlockchainUnavailableException("The chain did not answer");
		}
		catch (BlockchainException e) {
			throw new BlockchainException("The chain refused the request");
		}
		catch (RuntimeException e) {
			// not a decision of the chain: the outcome is unknown, so the same key may be retried
			throw new BlockchainUnavailableException("The chain did not answer");
		}
	}

	private static String key(String idempotencyKey) {
		if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > MAX_KEY_LENGTH) {
			throw new IllegalArgumentException("The idempotency key must be 1 to " + MAX_KEY_LENGTH + " characters");
		}
		return idempotencyKey;
	}

	private static String fingerprint(String kind, List<MintItem> items) {
		StringBuilder content = new StringBuilder(kind).append(':');
		for (MintItem item : items) {
			content.append(item.adcId()).append('|').append(item.wallet().value()).append('|')
					.append(item.issuanceHash().hex()).append('|').append(item.passportHash().hex()).append(';');
		}
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
					.digest(content.toString().getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
