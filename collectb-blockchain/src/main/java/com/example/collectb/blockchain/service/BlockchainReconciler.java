package com.example.collectb.blockchain.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.example.collectb.blockchain.model.ChainEventPage;
import com.example.collectb.blockchain.model.ChainEventState;
import com.example.collectb.blockchain.model.ChainEventType;
import com.example.collectb.blockchain.model.MintItem;
import com.example.collectb.blockchain.model.MintState;
import com.example.collectb.blockchain.model.MintView;
import com.example.collectb.blockchain.model.ObservedChainEvent;
import com.example.collectb.blockchain.model.ProofHash;
import com.example.collectb.blockchain.model.WalletAddress;
import com.example.collectb.blockchain.provider.ChainProvider;
import com.example.collectb.blockchain.service.BlockchainService.TokenRow;

/**
 * The reconciliation job of the blockchain context (B-05): it compares the platform's mint records with what the
 * chain reports, and does two things on each run.
 *
 * <p><b>Open mints.</b> Every record that is not final (SUBMITTED, CONFIRMING, REVERTED) is asked about at the chain
 * and moved only along {@link MintState#canMoveTo}, through the same rules as a read through the port. A SUBMITTED
 * record the chain does not know after {@code resubmitAfter} is a call that was lost before the chain saw it (the
 * intent of B-04 is stored with its wallet and hashes), so the whole request is submitted again under its own key,
 * which is idempotent. A record that the chain no longer knows after it had seen it is flagged, not changed.
 *
 * <p><b>Events.</b> The chain's event feed is read from a stored cursor and every event is stored once, identified by
 * transaction hash and log index, so a redelivered, repeated or reordered event only updates that row (confirmations
 * never go down, a CONFIRMED event never goes back). Each event is then matched to a record by its token. What does
 * not fit is <i>flagged</i> on the record ({@code mismatch_code}, first flag kept) and on the event
 * (disposition MISMATCH), never fixed: a confirmed mint reported as reverted, a mint to another wallet or in another
 * position than recorded, a transfer or burn the platform never asked for. Events for tokens the platform did not
 * mint end as IGNORED, once they are older than {@code unmatchedGrace} (the record may not know its token yet).
 * The cursor moves only in the transaction that stored the page, so a crash replays the page, which is safe.
 *
 * <p>Several instances may run at once: a record is locked while it changes and the cursor is compared before it
 * moves. Like {@link BlockchainService} it calls the chain with no transaction open.
 */
public class BlockchainReconciler {

	private static final Logger log = LoggerFactory.getLogger(BlockchainReconciler.class);

	/** What one run did. */
	public record Result(int eventsRead, int eventsStored, int matched, int ignored, int flagged, int refreshed,
			int resubmitted, int unreachable) {
	}

	private record EventRow(UUID eventId, String state, int confirmations, long block, String disposition,
			UUID tokenId, int delivery, String type, String tx, int logIndex, String chain, String contract,
			String tokenNumber, String to, String from) {
	}

	private final JdbcClient jdbc;
	private final TransactionOperations tx;
	private final ChainProvider provider;
	private final BlockchainService service;

	private final MintResendPolicy resendPolicy;

	public BlockchainReconciler(JdbcClient jdbc, TransactionOperations tx, ChainProvider provider,
			BlockchainService service) {
		this(jdbc, tx, provider, service, adcIds -> true);
	}

	public BlockchainReconciler(JdbcClient jdbc, TransactionOperations tx, ChainProvider provider,
			BlockchainService service, MintResendPolicy resendPolicy) {
		this.resendPolicy = Objects.requireNonNull(resendPolicy, "resendPolicy");
		this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
		this.tx = Objects.requireNonNull(tx, "tx");
		this.provider = Objects.requireNonNull(provider, "provider");
		this.service = Objects.requireNonNull(service, "service");
	}

	/**
	 * One run.
	 *
	 * @param consumer the cursor name (lower case, digits, dashes)
	 * @param batch how many open records and how many events per page
	 * @param resubmitAfter how long a SUBMITTED record the chain does not know waits before it is submitted again
	 * @param unmatchedGrace how long an event for an unknown token waits before it is ignored
	 */
	public Result run(String consumer, int batch, Duration resubmitAfter, Duration unmatchedGrace) {
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("Do not run the reconciler inside a transaction");
		}
		Objects.requireNonNull(consumer, "consumer");
		if (batch < 1 || batch > 500) {
			throw new IllegalArgumentException("batch must be between 1 and 500");
		}
		int[] c = new int[8];
		refreshOpen(batch, resubmitAfter, c);
		ingest(consumer, batch, c);
		rematch(batch, c);
		sweepUnmatched(unmatchedGrace, c);
		Result result = new Result(c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7]);
		if (result.flagged() > 0) {
			log.warn("Blockchain reconciliation flagged {} mismatches", result.flagged());
		}
		return result;
	}

	// ---- open mints ----

	private void refreshOpen(int batch, Duration resubmitAfter, int[] c) {
		List<TokenRow> open = jdbc.sql(BlockchainService.TOKEN_SELECT + """
				WHERE t.mint_state IN ('SUBMITTED', 'CONFIRMING', 'REVERTED')
				ORDER BY coalesce(t.last_reconciled_at, t.created_at) LIMIT :n
				""").param("n", batch).query(service::row).list();
		List<String> resubmitted = new ArrayList<>();
		for (TokenRow row : open) {
			try {
				Optional<MintView> answer = provider.findMint(row.requestKey(), row.adcId());
				if (answer.isPresent() && answer.get().adcId().equals(row.adcId())) {
					tx.executeWithoutResult(status -> {
						service.apply(row.tokenId(), answer.get());
						touch(row.tokenId());
					});
					c[5]++;
				}
				else if (row.state() == MintState.SUBMITTED) {
					if (old(row.tokenId(), resubmitAfter) && !resubmitted.contains(row.requestKey())) {
						resubmitted.add(row.requestKey());
						resubmit(row.requestKey());
						c[6]++;
					}
					else {
						tx.executeWithoutResult(status -> touch(row.tokenId()));
					}
				}
				else {
					if (Boolean.TRUE.equals(tx.execute(status -> {
						touch(row.tokenId());
						return flagInTransaction(row.tokenId(), "CHAIN_FORGOT_MINT");
					}))) {
						c[4]++;
					}
				}
			}
			catch (RuntimeException e) {
				c[7]++;
				try {
					tx.executeWithoutResult(status -> touch(row.tokenId()));
				}
				catch (RuntimeException again) {
					// the next run tries again
				}
			}
		}
	}

	private boolean old(UUID tokenId, Duration age) {
		return Boolean.TRUE.equals(jdbc.sql("SELECT updated_at < CURRENT_TIMESTAMP - (:s * interval '1 second') "
				+ "FROM blockchain_token WHERE token_id = :id").param("s", age.toSeconds()).param("id", tokenId)
				.query(Boolean.class).single());
	}

	/** Submits the request again with its own key, wallets and hashes; the chain returns what it already has. */
	private void resubmit(String key) {
		List<TokenRow> rows = jdbc.sql(BlockchainService.TOKEN_SELECT + " WHERE t.request_key = :k "
				+ "ORDER BY t.batch_position NULLS FIRST, t.adc_id").param("k", key).query(service::row).list();
		List<MintItem> items = new ArrayList<>();
		for (TokenRow row : rows) {
			var hashes = jdbc.sql("SELECT issuance_hash, passport_hash FROM blockchain_token WHERE token_id = :id")
					.param("id", row.tokenId()).query((rs, n) -> List.of(rs.getString(1), rs.getString(2))).single();
			items.add(new MintItem(row.adcId(), new WalletAddress(row.mintWallet()), new ProofHash(hashes.get(0)),
					new ProofHash(hashes.get(1))));
		}
		if (!resendPolicy.mayResend(rows.stream().map(TokenRow::adcId).toList())) {
			return;
		}
		if (!service.claimSend(key)) {
			return;
		}
		List<MintView> answer;
		try {
			answer = provider.submitMints(items, key);
		}
		catch (BlockchainUnavailableException | IdempotencyConflictException e) {
			throw e;
		}
		catch (BlockchainException e) {
			// a re-send is never the proof that a mint did not happen (see BlockchainService): only report it
			log.error("mint_resend_refused request_key={}: the chain refused a re-send by reconciliation", key);
			throw e;
		}
		if (answer.size() != rows.size()) {
			throw new BlockchainException("The chain answered with another number of mints");
		}
		tx.executeWithoutResult(status -> {
			for (int i = 0; i < rows.size(); i++) {
				if (answer.get(i).adcId().equals(rows.get(i).adcId())) {
					service.apply(rows.get(i).tokenId(), answer.get(i));
					touch(rows.get(i).tokenId());
				}
			}
		});
	}

	private void touch(UUID tokenId) {
		jdbc.sql("UPDATE blockchain_token SET last_reconciled_at = CURRENT_TIMESTAMP WHERE token_id = :id")
				.param("id", tokenId).update();
	}

	private void flag(UUID tokenId, String code) {
		tx.executeWithoutResult(status -> flagInTransaction(tokenId, code));
	}

	private boolean flagInTransaction(UUID tokenId, String code) {
		return jdbc.sql("UPDATE blockchain_token SET mismatch_code = :c, mismatch_at = CURRENT_TIMESTAMP, "
				+ "version = version + 1 WHERE token_id = :id AND mismatch_code IS NULL").param("c", code)
				.param("id", tokenId).update() > 0;
	}

	// ---- events ----

	private void ingest(String consumer, int batch, int[] c) {
		for (int page = 0; page < 20; page++) {
			String cursor = jdbc.sql("SELECT cursor_value FROM blockchain_cursor WHERE consumer = :c")
					.param("c", consumer).query(String.class).optional().orElse("");
			ChainEventPage events;
			try {
				events = provider.events(cursor, batch);
			}
			catch (RuntimeException e) {
				c[7]++;
				return;
			}
			if (events.nextCursor().length() > 200) {
				c[7]++;
				return;
			}
			boolean advanced = Boolean.TRUE.equals(tx.execute(status -> store(consumer, cursor, events, c)));
			if (!advanced || events.events().size() < batch || events.nextCursor().equals(cursor)) {
				return;
			}
		}
	}

	/** One transaction: the page, then the cursor, if nobody moved the cursor meanwhile. */
	private boolean store(String consumer, String cursor, ChainEventPage page, int[] c) {
		jdbc.sql("INSERT INTO blockchain_cursor (consumer, cursor_value) VALUES (:c, :v) ON CONFLICT DO NOTHING")
				.param("c", consumer).param("v", cursor).update();
		String current = jdbc.sql("SELECT cursor_value FROM blockchain_cursor WHERE consumer = :c FOR UPDATE")
				.param("c", consumer).query(String.class).single();
		if (!current.equals(cursor)) {
			return false; // another instance stored this page
		}
		for (ObservedChainEvent event : page.events()) {
			c[0]++;
			storeEvent(event, c);
		}
		jdbc.sql("UPDATE blockchain_cursor SET cursor_value = :v, updated_at = CURRENT_TIMESTAMP WHERE consumer = :c")
				.param("v", page.nextCursor()).param("c", consumer).update();
		return true;
	}

	private void storeEvent(ObservedChainEvent e, int[] c) {
		var token = e.token();
		if (token != null && (!token.chain().matches("[a-z0-9][a-z0-9-]{1,39}") || !token.tokenId().matches("0|[1-9][0-9]{0,77}"))) {
			c[7]++; // not something the tables can hold: skipped, so one bad event cannot stop the feed
			return;
		}
		int reported = e.state() == ChainEventState.CONFIRMED ? Math.max(1, e.confirmations()) : e.confirmations();
		int inserted = jdbc.sql("""
				INSERT INTO blockchain_event (tx_hash, log_index, block_number, event_type, chain, contract_address,
				       token_number, from_address, to_address, confirmations, event_state)
				VALUES (:tx, :log, :block, :type, :chain, :contract, :number, :from, :to, :conf, :state)
				ON CONFLICT (tx_hash, log_index) DO NOTHING
				""").param("tx", e.transactionHash().value()).param("log", e.logIndex()).param("block", e.blockNumber())
				.param("type", e.type().name()).param("chain", token == null ? null : token.chain())
				.param("contract", token == null ? null : token.contract().value())
				.param("number", token == null ? null : token.tokenId())
				.param("from", e.from() == null ? null : e.from().value()).param("to", e.to() == null ? null : e.to().value())
				.param("conf", reported).param("state", e.state().name()).update();
		EventRow row = jdbc.sql(EVENT_SELECT + " WHERE tx_hash = :tx AND log_index = :log FOR UPDATE")
				.param("tx", e.transactionHash().value()).param("log", e.logIndex()).query(this::eventRow).single();
		if (inserted == 0) {
			applyRedelivery(row, e);
		}
		else {
			c[1]++;
		}
		classify(eventById(row.eventId()), c);
	}

	private static final String EVENT_SELECT = """
			SELECT event_id, event_state, confirmations, block_number, disposition, token_id, delivery_count,
			       event_type, tx_hash, log_index, chain, contract_address, token_number, to_address, from_address
			FROM blockchain_event
			""";

	private EventRow eventRow(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
		return new EventRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3), rs.getLong(4), rs.getString(5),
				rs.getObject(6, UUID.class), rs.getInt(7), rs.getString(8), rs.getString(9), rs.getInt(10),
				rs.getString(11), rs.getString(12), rs.getString(13), rs.getString(14), rs.getString(15));
	}

	private EventRow eventById(UUID id) {
		return jdbc.sql(EVENT_SELECT + " WHERE event_id = :id").param("id", id).query(this::eventRow).single();
	}

	/**
	 * A repeat of a stored event: counted, and only a step forward is taken (more confirmations, CONFIRMING to
	 * CONFIRMED, REVERTED to anything). A CONFIRMED event reported REVERTED stays CONFIRMED and is a mismatch.
	 */
	private void applyRedelivery(EventRow stored, ObservedChainEvent e) {
		ChainEventState incoming = e.state();
		String state = stored.state();
		int confirmations = stored.confirmations();
		long block = stored.block();
		boolean revertedAfterConfirmed = state.equals("CONFIRMED") && incoming == ChainEventState.REVERTED;
		boolean stale = state.equals("CONFIRMED") && incoming != ChainEventState.CONFIRMED
				|| state.equals("CONFIRMING") && incoming == ChainEventState.CONFIRMING
						&& e.confirmations() < confirmations
;
		if (!stale) {
			state = incoming.name();
			confirmations = incoming == ChainEventState.REVERTED ? confirmations : Math.max(confirmations, reportedConfirmations(e));
			block = e.blockNumber();
		}
		jdbc.sql("""
				UPDATE blockchain_event SET event_state = :s, confirmations = :c, block_number = :b,
				       delivery_count = delivery_count + 1, last_seen_at = CURRENT_TIMESTAMP,
				       disposition = CASE WHEN :mismatch THEN 'MISMATCH' ELSE disposition END
				WHERE event_id = :id
				""").param("s", state).param("c", confirmations).param("b", block).param("mismatch", revertedAfterConfirmed)
				.param("id", stored.eventId()).update();
	}

	private static int reportedConfirmations(ObservedChainEvent e) {
		return e.state() == ChainEventState.CONFIRMED ? Math.max(1, e.confirmations()) : e.confirmations();
	}

	/** Matches an event to a record by its token, and flags what does not fit. */
	private void classify(EventRow event, int[] c) {
		if (event.type().equals("OTHER") || event.tokenNumber() == null) {
			setDisposition(event, "IGNORED", null);
			c[3]++;
			return;
		}
		var found = jdbc.sql("""
				SELECT token_id, mint_wallet_address, mint_state, mint_tx_hash, mint_block_number, mint_log_index
				FROM blockchain_token WHERE chain = :ch AND contract_address = :co AND token_number = :n
				""").param("ch", event.chain()).param("co", event.contract()).param("n", event.tokenNumber())
				.query((rs, n) -> new Object[] { rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
						rs.getString(4), (Long) rs.getObject(5), (Integer) rs.getObject(6) }).optional();
		if (found.isEmpty()) {
			return; // stays NEW until the grace has passed, see sweepUnmatched
		}
		Object[] t = found.get();
		UUID tokenId = (UUID) t[0];
		String mismatch = event.type().equals("TRANSFER") ? transferMismatch(event, tokenId)
				: event.type().equals("BURN") ? burnMismatch(event, tokenId)
				: mismatch(event, (String) t[1], (String) t[2], (String) t[3], (Long) t[4], (Integer) t[5]);
		if (UNDECIDED.equals(mismatch)) {
			// an earlier delivery (a REVERTED one) may have been matched; it has to be judged again
			if (event.disposition().equals("MATCHED")) {
				setDisposition(event, "NEW", null);
			}
			// stays NEW and goes to the back of rematch's queue, so waiting events cannot fill its batch
			jdbc.sql("UPDATE blockchain_event SET last_seen_at = clock_timestamp() WHERE event_id = :id")
					.param("id", event.eventId()).update();
			return;
		}
		if (mismatch == null) {
			if (!event.disposition().equals("MISMATCH")) {
				setDisposition(event, "MATCHED", tokenId);
				c[2]++;
			}
			return;
		}
		setDisposition(event, "MISMATCH", tokenId);
		if (flagInTransaction(tokenId, mismatch)) {
			c[4]++;
		}
	}

	/** A transfer event that cannot be judged yet. */
	private static final String UNDECIDED = "";

	/**
	 * A transfer event is the platform's when a request for exactly this move of this token was seen in the event's
	 * transaction (PK-34b), in its current one or in one a reorg replaced. The same wallets alone prove nothing: an
	 * event in an unknown transaction waits while such a request is open, or while the event itself may still be
	 * reverted, and is unexpected once neither is so.
	 */
	private String transferMismatch(EventRow e, UUID tokenId) {
		var candidates = jdbc.sql("""
				SELECT r.transfer_state, EXISTS (SELECT 1 FROM blockchain_transfer_hash h
				           WHERE h.request_key = r.request_key AND h.tx_hash = :tx),
				       coalesce(r.tx_hash = :tx, false)
				FROM blockchain_transfer_item i JOIN blockchain_transfer r USING (request_key)
				WHERE i.token_id = :token AND r.from_address = :from AND r.to_address = :to
				""").param("token", tokenId).param("from", e.from()).param("to", e.to()).param("tx", e.tx())
				.query((rs, n) -> new Candidate(rs.getString(1), rs.getBoolean(2), rs.getBoolean(3))).list();
		return judge(e, candidates, "UNEXPECTED_TRANSFER", "CONFIRMED_TRANSFER_REVERTED");
	}

	/** The same for a burn (PK-34c), matched by token and transaction: who held the token does not matter. */
	private String burnMismatch(EventRow e, UUID tokenId) {
		var candidates = jdbc.sql("""
				SELECT r.burn_state, EXISTS (SELECT 1 FROM blockchain_burn_hash h
				           WHERE h.request_key = r.request_key AND h.tx_hash = :tx),
				       coalesce(r.tx_hash = :tx, false)
				FROM blockchain_burn_item i JOIN blockchain_burn r USING (request_key)
				WHERE i.token_id = :token
				""").param("token", tokenId).param("tx", e.tx())
				.query((rs, n) -> new Candidate(rs.getString(1), rs.getBoolean(2), rs.getBoolean(3))).list();
		return judge(e, candidates, "UNEXPECTED_BURN", "CONFIRMED_BURN_REVERTED");
	}

	/** A request that could explain an event: its state, and whether it was ever or is now in the event's transaction. */
	private record Candidate(String state, boolean seen, boolean current) {
	}

	private static String judge(EventRow e, List<Candidate> candidates, String unexpected, String revertedCode) {
		if (candidates.isEmpty()) {
			return unexpected;
		}
		boolean reverted = e.state().equals("REVERTED") || e.disposition().equals("MISMATCH");
		if (candidates.stream().anyMatch(r -> r.current() && r.state().equals("CONFIRMED"))) {
			return reverted ? revertedCode : null;
		}
		if (reverted || candidates.stream().anyMatch(Candidate::seen)) {
			return null;
		}
		boolean open = candidates.stream().anyMatch(r -> !r.state().equals("CONFIRMED") && !r.state().equals("FAILED"));
		return open || !e.state().equals("CONFIRMED") ? UNDECIDED : unexpected;
	}

	/** The reason the event does not fit the record, or null. */
	private static String mismatch(EventRow e, String wallet, String mintState, String txHash, Long block, Integer log) {
		boolean sameTransaction = e.tx().equals(txHash);
		if (!e.type().equals("MINT")) {
			return "UNEXPECTED_TRANSFER";
		}
		if (e.state().equals("REVERTED")) {
			return sameTransaction && mintState.equals("CONFIRMED") ? "CONFIRMED_MINT_REVERTED" : null;
		}
		if (e.disposition().equals("MISMATCH") && sameTransaction && mintState.equals("CONFIRMED")) {
			return "CONFIRMED_MINT_REVERTED";
		}
		if (!wallet.equals(e.to())) {
			return "MINT_WALLET_DIFFERS";
		}
		if (mintState.equals("CONFIRMED") && !sameTransaction && txHash != null) {
			return "MINT_DUPLICATE"; // the token was confirmed in one transaction and is minted again in another
		}
		// a reorg may move the same transaction to another block, so the position is compared only when both are final
		if (sameTransaction && mintState.equals("CONFIRMED") && e.state().equals("CONFIRMED")
				&& (log != null && log != e.logIndex() || block != null && block != e.block())) {
			return "MINT_POSITION_DIFFERS";
		}
		return null;
	}

	private void setDisposition(EventRow event, String disposition, UUID tokenId) {
		jdbc.sql("UPDATE blockchain_event SET disposition = :d, token_id = :t WHERE event_id = :id")
				.param("d", disposition).param("t", tokenId).param("id", event.eventId()).update();
	}

	/** Events that arrived before their record knew its token: matched now that it does. */
	private void rematch(int batch, int[] c) {
		List<UUID> ids = jdbc.sql("SELECT e.event_id FROM blockchain_event e JOIN blockchain_token t ON t.chain = e.chain "
				+ "AND t.contract_address = e.contract_address AND t.token_number = e.token_number "
				+ "WHERE e.disposition = 'NEW' ORDER BY e.last_seen_at LIMIT :n").param("n", batch)
				.query(UUID.class).list();
		for (UUID id : ids) {
			try {
				tx.executeWithoutResult(status -> classify(eventById(id), c));
			}
			catch (RuntimeException e) {
				c[7]++;
			}
		}
	}

	/** Events for tokens the platform does not know, once older than the grace, are not the platform's. */
	private void sweepUnmatched(Duration grace, int[] c) {
		c[3] += jdbc.sql("UPDATE blockchain_event SET disposition = 'IGNORED' WHERE disposition = 'NEW' "
				+ "AND token_id IS NULL AND NOT EXISTS (SELECT 1 FROM blockchain_token t WHERE t.chain = blockchain_event.chain AND t.contract_address = blockchain_event.contract_address AND t.token_number = blockchain_event.token_number) AND first_seen_at < CURRENT_TIMESTAMP - (:s * interval '1 second')")
				.param("s", grace.toSeconds()).update();
	}
}
