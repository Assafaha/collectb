package com.example.collectb.blockchain.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionOperations;

import com.example.collectb.blockchain.model.BurnItem;
import com.example.collectb.blockchain.model.BurnView;
import com.example.collectb.blockchain.model.MintFailure;
import com.example.collectb.blockchain.model.MintState;
import com.example.collectb.blockchain.model.TokenRef;
import com.example.collectb.blockchain.model.TransactionHash;
import com.example.collectb.blockchain.model.WalletAddress;
import com.example.collectb.blockchain.provider.ChainProvider;

/**
 * Burns of minted tokens (PK-34c), in the same order as a transfer: the request and its tokens are stored first, the
 * chain is called with no transaction open, and the answer is applied along {@link MintState#canMoveTo}. While a request
 * is live its tokens are BURN_PENDING, so nothing else can move them; they are BURNED only when the burn is CONFIRMED. A
 * token flagged by reconciliation is burned like any other: its card is already void.
 */
final class BlockchainBurns {

	private static final Logger log = LoggerFactory.getLogger(BlockchainBurns.class);

	private record Request(String fingerprint, BurnView view) {
	}

	private record Held(UUID tokenId, String status) {
	}

	private final JdbcClient jdbc;
	private final TransactionOperations tx;
	private final ChainProvider provider;
	private final int requiredConfirmations;

	BlockchainBurns(JdbcClient jdbc, TransactionOperations tx, ChainProvider provider, int requiredConfirmations) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.provider = provider;
		this.requiredConfirmations = requiredConfirmations;
	}

	BurnView submit(Collection<UUID> adcIds, String key) {
		if (adcIds == null || adcIds.isEmpty() || adcIds.size() > 500) {
			throw new IllegalArgumentException("between 1 and 500 ADCs are required");
		}
		TreeSet<UUID> adcs = new TreeSet<>(adcIds);
		String fingerprint = fingerprint(adcs);
		Request request;
		try {
			request = Objects.requireNonNull(tx.execute(status -> register(adcs, key, fingerprint)));
		}
		catch (DataIntegrityViolationException e) {
			throw new BlockchainUnavailableException("The burn could not be stored; retry with the same key");
		}
		if (request.view().state().isFinal() || !claimSend(key)) {
			return stored(key).orElseThrow().view();
		}
		List<BurnItem> items = itemsOf(key);
		BurnView answer;
		try {
			answer = provider.submitBurn(items, key);
		}
		catch (IdempotencyConflictException e) {
			throw new IdempotencyConflictException("The key was already used with other content");
		}
		catch (BlockchainUnavailableException e) {
			throw new BlockchainUnavailableException("The chain did not answer");
		}
		catch (BlockchainException e) {
			return recordRefusal(key);
		}
		catch (RuntimeException e) {
			throw new BlockchainUnavailableException("The chain did not answer");
		}
		return record(key, answer);
	}

	/** The burn under the key, refreshed from the chain while it is not final; the stored record if that fails. */
	Optional<BurnView> find(String key) {
		Optional<Request> request = stored(key);
		if (request.isEmpty() || request.get().view().state().isFinal()) {
			return request.map(Request::view);
		}
		try {
			Optional<BurnView> answer = provider.findBurn(key);
			if (answer.isPresent()) {
				return Optional.of(record(key, answer.get()));
			}
			if (request.get().view().state() != MintState.SUBMITTED) {
				tx.executeWithoutResult(status -> flag(key, "CHAIN_FORGOT_BURN"));
			}
		}
		catch (RuntimeException e) {
			// the chain cannot be reached: the stored record is what we have
		}
		return Optional.of(request.get().view());
	}

	private BurnView record(String key, BurnView answer) {
		try {
			return Objects.requireNonNull(tx.execute(status -> apply(key, answer)));
		}
		catch (DataIntegrityViolationException e) {
			throw new BlockchainUnavailableException("The answer could not be stored; retry with the same key");
		}
	}

	private Request register(TreeSet<UUID> adcs, String key, String fingerprint) {
		Optional<Request> existing = sameRequest(key, fingerprint);
		if (existing.isPresent()) {
			return existing.get();
		}
		List<Held> tokens = jdbc.sql("""
				SELECT token_id, token_status FROM blockchain_token
				WHERE adc_id IN (:adcs) AND mint_state = 'CONFIRMED'
				ORDER BY adc_id FOR UPDATE
				""").param("adcs", adcs)
				.query((rs, n) -> new Held(rs.getObject(1, UUID.class), rs.getString(2))).list();
		// a call with the same key may have registered while we waited for the locks
		existing = sameRequest(key, fingerprint);
		if (existing.isPresent()) {
			return existing.get();
		}
		if (tokens.size() != adcs.size()) {
			throw new BurnNotReadyException("Not every ADC has a minted token");
		}
		if (!tokens.stream().allMatch(t -> t.status().equals("MINTED") || t.status().equals("TRANSFERRED"))) {
			throw new BurnNotReadyException("A token is moving, held or burned");
		}
		jdbc.sql("""
				INSERT INTO blockchain_burn (request_key, fingerprint, item_count, required_confirmations)
				VALUES (:key, :fingerprint, :count, :required)
				""").param("key", key).param("fingerprint", fingerprint).param("count", tokens.size())
				.param("required", requiredConfirmations).update();
		for (int i = 0; i < tokens.size(); i++) {
			jdbc.sql("INSERT INTO blockchain_burn_item (request_key, token_id, position) VALUES (:key, :token, :p)")
					.param("key", key).param("token", tokens.get(i).tokenId()).param("p", i).update();
		}
		jdbc.sql("""
				UPDATE blockchain_token SET token_status = 'BURN_PENDING', version = version + 1,
				       updated_at = CURRENT_TIMESTAMP
				WHERE token_id IN (SELECT token_id FROM blockchain_burn_item WHERE request_key = :key)
				""").param("key", key).update();
		return stored(key).orElseThrow();
	}

	/** Counts a send, committed before the chain is called. False when the request is final: nothing may be sent. */
	private boolean claimSend(String key) {
		return Boolean.TRUE.equals(tx.execute(status -> {
			lock(key);
			if (stored(key).orElseThrow().view().state().isFinal()) {
				return false;
			}
			jdbc.sql("UPDATE blockchain_burn SET send_count = send_count + 1 WHERE request_key = :key")
					.param("key", key).update();
			return true;
		}));
	}

	/** As for a mint (B-04b): a refusal settles the burn only when it answers the only send of the key. */
	private BurnView recordRefusal(String key) {
		BurnView recorded = tx.execute(status -> {
			int sends = lock(key);
			BurnView view = stored(key).orElseThrow().view();
			if (sends != 1 || view.state() != MintState.SUBMITTED) {
				return null;
			}
			return apply(key, new BurnView(key, MintState.FAILED, null, null, 0, view.requiredConfirmations(),
					MintFailure.REJECTED));
		});
		if (recorded == null) {
			log.error("burn_resend_refused request_key={}: the chain refused a send that was not the only one", key);
			throw new BlockchainUnavailableException(
					"The chain refused a repeat of the request; whether an earlier send went through is not known");
		}
		return recorded;
	}

	/** Locks the request row and applies the chain's view if the lifecycle allows the move; returns it as it is. */
	private BurnView apply(String key, BurnView view) {
		lock(key);
		BurnView row = stored(key).orElseThrow().view();
		if (row.state().isFinal()) {
			return row;
		}
		if (!view.key().equals(key)) {
			flag(key, "BURN_CONTENT_DIFFERS");
			return row;
		}
		if (view.transactionHash() != null) {
			// before the answer is judged: also the hash of an answer that is not applied is one of ours
			jdbc.sql("INSERT INTO blockchain_burn_hash (request_key, tx_hash) VALUES (:key, :tx) ON CONFLICT DO NOTHING")
					.param("key", key).param("tx", view.transactionHash().value()).update();
		}
		if (row.state() != view.state() && !row.state().canMoveTo(view.state())) {
			if (!view.state().canMoveTo(row.state())) {
				flag(key, "ILLEGAL_MOVE");
			}
			return row; // otherwise the answer is only behind the record
		}
		if (row.state() == view.state() && view.confirmations() < row.confirmations()) {
			return row; // a slower, older answer
		}
		jdbc.sql("""
				UPDATE blockchain_burn SET burn_state = :state, failure_code = :failure,
				       confirmations = :confirmations, required_confirmations = :required, tx_hash = :tx,
				       block_number = :block, updated_at = CURRENT_TIMESTAMP
				WHERE request_key = :key
				""").param("state", view.state().name())
				.param("failure", view.failure() == null ? null : view.failure().name())
				.param("confirmations", view.confirmations()).param("required", view.requiredConfirmations())
				.param("tx", view.transactionHash() == null ? null : view.transactionHash().value())
				.param("block", view.blockNumber()).param("key", key).update();
		if (view.state() == MintState.CONFIRMED) {
			jdbc.sql("""
					UPDATE blockchain_token SET token_status = 'BURNED', version = version + 1,
					       updated_at = CURRENT_TIMESTAMP
					WHERE token_id IN (SELECT token_id FROM blockchain_burn_item WHERE request_key = :key)
					""").param("key", key).update();
		}
		else if (view.state() == MintState.FAILED) {
			jdbc.sql("""
					UPDATE blockchain_token t SET token_status = CASE WHEN EXISTS (
					           SELECT 1 FROM blockchain_transfer_item i JOIN blockchain_transfer r USING (request_key)
					           WHERE i.token_id = t.token_id AND r.transfer_state = 'CONFIRMED')
					       THEN 'TRANSFERRED' ELSE 'MINTED' END,
					       version = version + 1, updated_at = CURRENT_TIMESTAMP
					WHERE t.token_status = 'BURN_PENDING'
					  AND t.token_id IN (SELECT token_id FROM blockchain_burn_item WHERE request_key = :key)
					""").param("key", key).update();
		}
		return stored(key).orElseThrow().view();
	}

	private void flag(String key, String code) {
		if (jdbc.sql("UPDATE blockchain_burn SET mismatch_code = :code, mismatch_at = CURRENT_TIMESTAMP "
				+ "WHERE request_key = :key AND mismatch_code IS NULL").param("code", code).param("key", key).update() > 0) {
			log.error("burn_flagged request_key={} code={}", key, code);
		}
	}

	private int lock(String key) {
		return jdbc.sql("SELECT send_count FROM blockchain_burn WHERE request_key = :key FOR NO KEY UPDATE")
				.param("key", key).query(Integer.class).single();
	}

	private Optional<Request> sameRequest(String key, String fingerprint) {
		Optional<Request> request = stored(key);
		if (request.isPresent() && !request.get().fingerprint().equals(fingerprint)) {
			throw new IdempotencyConflictException("The key was already used with other content");
		}
		return request;
	}

	private Optional<Request> stored(String key) {
		return jdbc.sql("""
				SELECT fingerprint, burn_state, tx_hash, block_number, confirmations, required_confirmations,
				       failure_code
				FROM blockchain_burn WHERE request_key = :key
				""").param("key", key).query((rs, n) -> {
			String hash = rs.getString(3);
			String failure = rs.getString(7);
			return new Request(rs.getString(1), new BurnView(key, MintState.valueOf(rs.getString(2)),
					hash == null ? null : new TransactionHash(hash), (Long) rs.getObject(4), rs.getInt(5), rs.getInt(6),
					failure == null ? null : MintFailure.valueOf(failure)));
		}).optional();
	}

	private List<BurnItem> itemsOf(String key) {
		return jdbc.sql("""
				SELECT t.chain, t.contract_address, t.token_number, t.owner_wallet_address
				FROM blockchain_burn_item i JOIN blockchain_token t ON t.token_id = i.token_id
				WHERE i.request_key = :key ORDER BY i.position
				""").param("key", key).query((rs, n) -> new BurnItem(new TokenRef(rs.getString(1),
				new WalletAddress(rs.getString(2)), rs.getString(3)), new WalletAddress(rs.getString(4)))).list();
	}

	private static String fingerprint(TreeSet<UUID> adcs) {
		StringBuilder content = new StringBuilder("burn:");
		adcs.forEach(adc -> content.append(adc).append(';'));
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
					.digest(content.toString().getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
