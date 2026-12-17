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

import com.example.collectb.blockchain.model.MintFailure;
import com.example.collectb.blockchain.model.MintState;
import com.example.collectb.blockchain.model.TokenRef;
import com.example.collectb.blockchain.model.TransactionHash;
import com.example.collectb.blockchain.model.TransferView;
import com.example.collectb.blockchain.model.WalletAddress;
import com.example.collectb.blockchain.provider.ChainProvider;

/**
 * Transfers of minted tokens (PK-34b), in the same order as a mint: the request and its tokens are stored first, the
 * chain is called with no transaction open, and the answer is applied along {@link MintState#canMoveTo}. The sending
 * wallet is the recorded owner of the tokens, never a caller's claim. While a request is live its tokens are
 * TRANSFER_PENDING, so no second request can take them; they get the new owner only when the transfer is CONFIRMED.
 */
final class BlockchainTransfers {

	private static final Logger log = LoggerFactory.getLogger(BlockchainTransfers.class);

	private record Request(String fingerprint, TransferView view) {
	}

	private record Held(UUID tokenId, String status, String owner, boolean flagged) {
	}

	private final JdbcClient jdbc;
	private final TransactionOperations tx;
	private final ChainProvider provider;
	private final int requiredConfirmations;

	BlockchainTransfers(JdbcClient jdbc, TransactionOperations tx, ChainProvider provider, int requiredConfirmations) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.provider = provider;
		this.requiredConfirmations = requiredConfirmations;
	}

	TransferView submit(Collection<UUID> adcIds, WalletAddress to, String key) {
		Objects.requireNonNull(to, "to");
		if (adcIds == null || adcIds.isEmpty() || adcIds.size() > 500) {
			throw new IllegalArgumentException("between 1 and 500 ADCs are required");
		}
		TreeSet<UUID> adcs = new TreeSet<>(adcIds);
		String fingerprint = fingerprint(adcs, to);
		Request request;
		try {
			request = Objects.requireNonNull(tx.execute(status -> register(adcs, to, key, fingerprint)));
		}
		catch (DataIntegrityViolationException e) {
			throw new BlockchainUnavailableException("The transfer could not be stored; retry with the same key");
		}
		if (request.view().state().isFinal() || !claimSend(key)) {
			return stored(key).orElseThrow().view();
		}
		List<TokenRef> tokens = tokensOf(key);
		TransferView answer;
		try {
			answer = provider.submitTransfer(tokens, request.view().from(), to, key);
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

	/** The transfer under the key, refreshed from the chain while it is not final; the stored record if that fails. */
	Optional<TransferView> find(String key) {
		Optional<Request> request = stored(key);
		if (request.isEmpty() || request.get().view().state().isFinal()) {
			return request.map(Request::view);
		}
		try {
			Optional<TransferView> answer = provider.findTransfer(key);
			if (answer.isPresent()) {
				return Optional.of(record(key, answer.get()));
			}
			if (request.get().view().state() != MintState.SUBMITTED) {
				tx.executeWithoutResult(status -> flag(key, "CHAIN_FORGOT_TRANSFER"));
			}
		}
		catch (RuntimeException e) {
			// the chain cannot be reached: the stored record is what we have
		}
		return Optional.of(request.get().view());
	}

	private TransferView record(String key, TransferView answer) {
		try {
			return Objects.requireNonNull(tx.execute(status -> apply(key, answer)));
		}
		catch (DataIntegrityViolationException e) {
			throw new BlockchainUnavailableException("The answer could not be stored; retry with the same key");
		}
	}

	private Request register(TreeSet<UUID> adcs, WalletAddress to, String key, String fingerprint) {
		Optional<Request> existing = sameRequest(key, fingerprint);
		if (existing.isPresent()) {
			return existing.get();
		}
		List<Held> tokens = jdbc.sql("""
				SELECT token_id, token_status, owner_wallet_address, mismatch_code IS NOT NULL AS flagged
				FROM blockchain_token WHERE adc_id IN (:adcs) AND mint_state = 'CONFIRMED'
				ORDER BY adc_id FOR UPDATE
				""").param("adcs", adcs).query((rs, n) -> new Held(rs.getObject(1, UUID.class), rs.getString(2),
				rs.getString(3), rs.getBoolean(4))).list();
		// a call with the same key may have registered while we waited for the locks
		existing = sameRequest(key, fingerprint);
		if (existing.isPresent()) {
			return existing.get();
		}
		if (tokens.size() != adcs.size()) {
			throw new TransferNotReadyException("Not every ADC has a minted token");
		}
		if (tokens.stream().anyMatch(Held::flagged)) {
			throw new TransferNotReadyException("A token is flagged for review");
		}
		if (!tokens.stream().allMatch(t -> t.status().equals("MINTED") || t.status().equals("TRANSFERRED"))) {
			throw new TransferNotReadyException("A token is moving or held");
		}
		String from = tokens.get(0).owner();
		if (!tokens.stream().allMatch(t -> from.equals(t.owner()))) {
			throw new TransferNotReadyException("The tokens are not in one wallet");
		}
		if (from.equals(to.value())) {
			throw new TransferNotReadyException("The tokens are already in this wallet");
		}
		jdbc.sql("""
				INSERT INTO blockchain_transfer (request_key, fingerprint, from_address, to_address, item_count,
				       required_confirmations)
				VALUES (:key, :fingerprint, :from, :to, :count, :required)
				""").param("key", key).param("fingerprint", fingerprint).param("from", from).param("to", to.value())
				.param("count", tokens.size()).param("required", requiredConfirmations).update();
		for (int i = 0; i < tokens.size(); i++) {
			jdbc.sql("INSERT INTO blockchain_transfer_item (request_key, token_id, position) VALUES (:key, :token, :p)")
					.param("key", key).param("token", tokens.get(i).tokenId()).param("p", i).update();
		}
		jdbc.sql("""
				UPDATE blockchain_token SET token_status = 'TRANSFER_PENDING', version = version + 1,
				       updated_at = CURRENT_TIMESTAMP
				WHERE token_id IN (SELECT token_id FROM blockchain_transfer_item WHERE request_key = :key)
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
			// a token may have been flagged since the request was stored. Not a failure: an earlier send may have landed
			if (jdbc.sql("""
					SELECT count(*) FROM blockchain_transfer_item i JOIN blockchain_token t ON t.token_id = i.token_id
					WHERE i.request_key = :key AND t.mismatch_code IS NOT NULL
					""").param("key", key).query(Integer.class).single() > 0) {
				throw new TransferNotReadyException("A token is flagged for review");
			}
			jdbc.sql("UPDATE blockchain_transfer SET send_count = send_count + 1 WHERE request_key = :key")
					.param("key", key).update();
			return true;
		}));
	}

	/** As for a mint (B-04b): a refusal settles the transfer only when it answers the only send of the key. */
	private TransferView recordRefusal(String key) {
		TransferView recorded = tx.execute(status -> {
			int sends = lock(key);
			TransferView view = stored(key).orElseThrow().view();
			if (sends != 1 || view.state() != MintState.SUBMITTED) {
				return null;
			}
			return apply(key, new TransferView(key, MintState.FAILED, view.from(), view.to(), null, null, 0,
					view.requiredConfirmations(), MintFailure.REJECTED));
		});
		if (recorded == null) {
			log.error("transfer_resend_refused request_key={}: the chain refused a send that was not the only one", key);
			throw new BlockchainUnavailableException(
					"The chain refused a repeat of the request; whether an earlier send went through is not known");
		}
		return recorded;
	}

	/** Locks the request row and applies the chain's view if the lifecycle allows the move; returns it as it is. */
	private TransferView apply(String key, TransferView view) {
		lock(key);
		TransferView row = stored(key).orElseThrow().view();
		if (row.state().isFinal()) {
			return row;
		}
		if (!row.from().equals(view.from()) || !row.to().equals(view.to())) {
			flag(key, "TRANSFER_CONTENT_DIFFERS");
			jdbc.sql("""
					UPDATE blockchain_token SET mismatch_code = 'TRANSFER_CONTENT_DIFFERS', mismatch_at = CURRENT_TIMESTAMP,
					       version = version + 1
					WHERE mismatch_code IS NULL
					  AND token_id IN (SELECT token_id FROM blockchain_transfer_item WHERE request_key = :key)
					""").param("key", key).update();
			return row;
		}
		if (view.transactionHash() != null) {
			// before the answer is judged: also the hash of an answer that is not applied is one of ours
			jdbc.sql("INSERT INTO blockchain_transfer_hash (request_key, tx_hash) VALUES (:key, :tx) ON CONFLICT DO NOTHING")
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
				UPDATE blockchain_transfer SET transfer_state = :state, failure_code = :failure,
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
					UPDATE blockchain_token SET token_status = 'TRANSFERRED', owner_wallet_address = :to,
					       version = version + 1, updated_at = CURRENT_TIMESTAMP
					WHERE token_id IN (SELECT token_id FROM blockchain_transfer_item WHERE request_key = :key)
					""").param("to", row.to().value()).param("key", key).update();
		}
		else if (view.state() == MintState.FAILED) {
			jdbc.sql("""
					UPDATE blockchain_token t SET token_status = CASE WHEN EXISTS (
					           SELECT 1 FROM blockchain_transfer_item i JOIN blockchain_transfer r USING (request_key)
					           WHERE i.token_id = t.token_id AND r.transfer_state = 'CONFIRMED')
					       THEN 'TRANSFERRED' ELSE 'MINTED' END,
					       version = version + 1, updated_at = CURRENT_TIMESTAMP
					WHERE t.token_status = 'TRANSFER_PENDING'
					  AND t.token_id IN (SELECT token_id FROM blockchain_transfer_item WHERE request_key = :key)
					""").param("key", key).update();
		}
		return stored(key).orElseThrow().view();
	}

	private void flag(String key, String code) {
		if (jdbc.sql("UPDATE blockchain_transfer SET mismatch_code = :code, mismatch_at = CURRENT_TIMESTAMP "
				+ "WHERE request_key = :key AND mismatch_code IS NULL").param("code", code).param("key", key).update() > 0) {
			log.error("transfer_flagged request_key={} code={}", key, code);
		}
	}

	private int lock(String key) {
		return jdbc.sql("SELECT send_count FROM blockchain_transfer WHERE request_key = :key FOR NO KEY UPDATE")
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
				SELECT fingerprint, transfer_state, from_address, to_address, tx_hash, block_number, confirmations,
				       required_confirmations, failure_code
				FROM blockchain_transfer WHERE request_key = :key
				""").param("key", key).query((rs, n) -> {
			String hash = rs.getString(5);
			String failure = rs.getString(9);
			return new Request(rs.getString(1), new TransferView(key, MintState.valueOf(rs.getString(2)),
					new WalletAddress(rs.getString(3)), new WalletAddress(rs.getString(4)),
					hash == null ? null : new TransactionHash(hash), (Long) rs.getObject(6), rs.getInt(7), rs.getInt(8),
					failure == null ? null : MintFailure.valueOf(failure)));
		}).optional();
	}

	private List<TokenRef> tokensOf(String key) {
		return jdbc.sql("""
				SELECT t.chain, t.contract_address, t.token_number
				FROM blockchain_transfer_item i JOIN blockchain_token t ON t.token_id = i.token_id
				WHERE i.request_key = :key ORDER BY i.position
				""").param("key", key).query((rs, n) -> new TokenRef(rs.getString(1),
				new WalletAddress(rs.getString(2)), rs.getString(3))).list();
	}

	private static String fingerprint(TreeSet<UUID> adcs, WalletAddress to) {
		StringBuilder content = new StringBuilder(to.value()).append(':');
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
