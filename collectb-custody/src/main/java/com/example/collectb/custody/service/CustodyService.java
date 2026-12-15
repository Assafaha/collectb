package com.example.collectb.custody.service;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionOperations;

import com.example.collectb.custody.model.CustodyWallet;
import com.example.collectb.custody.model.WalletStatus;
import com.example.collectb.custody.provider.CustodyProvider;
import com.example.collectb.custody.provider.ProviderWallet;

/**
 * The custody context's implementation of {@link CustodyPort} (K-04): it keeps the collector-to-wallet mapping in the
 * custody tables and drives a {@link CustodyProvider}.
 *
 * <p>Every operation follows the same order. A short transaction validates, takes the row lock that serialises
 * concurrent callers (the collector's custody account, or the wallet) and stores the intent (the wallet in status
 * CREATED, or a {@code custody_request} row) before anything is sent to the provider. The provider is called with no
 * transaction open, keyed by something stable (the wallet id, or the caller's idempotency key), so a repeat reaches the
 * same result at the provider too. A second short transaction records the answer. A crash or a provider timeout
 * therefore leaves a stored intent that the same key drives to its end; nothing is lost and nothing is created twice.
 *
 * <p>One collector has one custody account and at most one wallet that is not CLOSED (also enforced by a unique
 * index), so concurrent first calls end with one wallet. Every wallet gets the provider's account and wallet
 * references and its public address once the provider has answered; none of that crosses the port.
 */
public class CustodyService implements CustodyPort {

	public static final int MAX_KEY_LENGTH = 200;

	private static final Pattern REASON_CODE = Pattern.compile("[A-Z][A-Z0-9_]{1,49}");

	private enum Operation {
		RESOLVE(null, EnumSet.noneOf(WalletStatus.class)),
		SUSPEND(WalletStatus.SUSPENDED, EnumSet.of(WalletStatus.CREATED, WalletStatus.ACTIVE, WalletStatus.RECOVERY_PENDING)),
		REINSTATE(WalletStatus.ACTIVE, EnumSet.of(WalletStatus.SUSPENDED)),
		BEGIN_RECOVERY(WalletStatus.RECOVERY_PENDING, EnumSet.of(WalletStatus.SUSPENDED)),
		COMPLETE_RECOVERY(WalletStatus.ACTIVE, EnumSet.of(WalletStatus.RECOVERY_PENDING)),
		CLOSE(WalletStatus.CLOSED, EnumSet.of(WalletStatus.CREATED, WalletStatus.ACTIVE, WalletStatus.SUSPENDED,
				WalletStatus.RECOVERY_PENDING));

		final WalletStatus target;
		/** The statuses this operation starts from (each also a move the lifecycle table allows). */
		final Set<WalletStatus> from;

		Operation(WalletStatus target, Set<WalletStatus> from) {
			this.target = target;
			this.from = from;
		}

		boolean allowsFrom(WalletStatus status) {
			return from.contains(status) && status.canMoveTo(target);
		}
	}

	private record WalletRow(UUID walletId, UUID collectorId, String providerRef, String address,
			WalletStatus status) {

		CustodyWallet toWallet() {
			return new CustodyWallet(walletId, collectorId, status);
		}
	}

	private record RequestRow(UUID requestId, String operation, UUID collectorId, UUID walletId, String targetStatus,
			String outcome) {
	}

	private static final String WALLET_SELECT = """
			SELECT w.wallet_id, a.collector_id, w.provider_wallet_ref, w.wallet_address, w.wallet_status
			FROM custodial_wallet w JOIN custody_account a ON a.custody_account_id = w.custody_account_id
			""";

	private final JdbcClient jdbc;
	private final TransactionOperations tx;
	private final CustodyProvider provider;
	private final String providerName;

	public CustodyService(JdbcClient jdbc, TransactionOperations tx, CustodyProvider provider, String providerName) {
		this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
		this.tx = Objects.requireNonNull(tx, "tx");
		this.provider = Objects.requireNonNull(provider, "provider");
		this.providerName = Objects.requireNonNull(providerName, "providerName");
	}

	@Override
	public CustodyWallet resolveOrCreateWallet(UUID collectorId, String idempotencyKey) {
		Objects.requireNonNull(collectorId, "collectorId");
		String key = key(idempotencyKey);
		WalletRow stored = tx.execute(status -> registerResolve(collectorId, key));
		return confirm(stored).toWallet();
	}

	@Override
	public Optional<CustodyWallet> findWallet(UUID walletId) {
		Objects.requireNonNull(walletId, "walletId");
		return jdbc.sql(WALLET_SELECT + " WHERE w.wallet_id = :id").param("id", walletId).query(this::row).optional()
				.map(WalletRow::toWallet);
	}

	@Override
	public Optional<String> findActiveWalletAddress(UUID walletId) {
		Objects.requireNonNull(walletId, "walletId");
		return jdbc.sql("SELECT wallet_address FROM custodial_wallet WHERE wallet_id = :id AND wallet_status = 'ACTIVE' "
				+ "AND wallet_address IS NOT NULL").param("id", walletId).query(String.class).optional();
	}

	/** The collector's current wallet: the one that is not CLOSED, else the latest closed one. */
	@Override
	public Optional<CustodyWallet> findWalletOfCollector(UUID collectorId) {
		Objects.requireNonNull(collectorId, "collectorId");
		return jdbc.sql(WALLET_SELECT + " WHERE a.collector_id = :c ORDER BY (w.wallet_status = 'CLOSED'), w.created_at DESC"
				+ " LIMIT 1").param("c", collectorId).query(this::row).optional().map(WalletRow::toWallet);
	}

	@Override
	public CustodyWallet suspend(UUID walletId, String reasonCode, String idempotencyKey) {
		return change(Operation.SUSPEND, walletId, reason(reasonCode), idempotencyKey);
	}

	@Override
	public CustodyWallet reinstate(UUID walletId, String idempotencyKey) {
		return change(Operation.REINSTATE, walletId, null, idempotencyKey);
	}

	@Override
	public CustodyWallet beginRecovery(UUID walletId, String idempotencyKey) {
		return change(Operation.BEGIN_RECOVERY, walletId, null, idempotencyKey);
	}

	@Override
	public CustodyWallet completeRecovery(UUID walletId, String idempotencyKey) {
		return change(Operation.COMPLETE_RECOVERY, walletId, null, idempotencyKey);
	}

	@Override
	public CustodyWallet closeWallet(UUID walletId, String reasonCode, String idempotencyKey) {
		return change(Operation.CLOSE, walletId, reason(reasonCode), idempotencyKey);
	}

	// ---- resolve or create ----

	/** Transaction 1: the account, the wallet (created in CREATED when there is none) and the request record. */
	private WalletRow registerResolve(UUID collectorId, String key) {
		try {
			jdbc.sql("INSERT INTO custody_account (collector_id, provider) VALUES (:c, :p) ON CONFLICT (collector_id) DO NOTHING")
					.param("c", collectorId).param("p", providerName).update();
		}
		catch (DataIntegrityViolationException e) {
			throw new CustodyException("Unknown collector");
		}
		// the lock that serialises concurrent first calls for this collector
		UUID accountId = jdbc.sql("SELECT custody_account_id FROM custody_account WHERE collector_id = :c FOR UPDATE")
				.param("c", collectorId).query(UUID.class).single();
		Optional<RequestRow> request = request(key);
		if (request.isPresent() && (!Operation.RESOLVE.name().equals(request.get().operation())
				|| !collectorId.equals(request.get().collectorId()))) {
			throw new CustodyException("The idempotency key was already used for another request");
		}
		WalletRow open = jdbc.sql(WALLET_SELECT + " WHERE w.custody_account_id = :a AND w.wallet_status <> 'CLOSED' FOR UPDATE OF w")
				.param("a", accountId).query(this::row).optional().orElse(null);
		if (open == null) {
			UUID walletId = jdbc.sql("INSERT INTO custodial_wallet (custody_account_id) VALUES (:a) RETURNING wallet_id")
					.param("a", accountId).query(UUID.class).single();
			open = new WalletRow(walletId, collectorId, null, null, WalletStatus.CREATED);
		}
		if (request.isEmpty()) {
			record(key, Operation.RESOLVE, collectorId, open.walletId(), null, null, "DONE");
		}
		else if (!open.walletId().equals(request.get().walletId())) {
			// the earlier wallet has been closed since; the key now stands for its replacement
			jdbc.sql("UPDATE custody_request SET wallet_id = :w, updated_at = now() WHERE request_id = :r")
					.param("w", open.walletId()).param("r", request.get().requestId()).update();
		}
		return open;
	}

	/**
	 * Gets the provider's references and, for a wallet still CREATED, its answer. Outside any transaction; repeats are
	 * harmless because the provider is keyed by the wallet id.
	 */
	private WalletRow confirm(WalletRow wallet) {
		if (wallet.status() != WalletStatus.CREATED && wallet.providerRef() != null) {
			return wallet;
		}
		ProviderWallet answer;
		try {
			answer = provider.createWallet(wallet.collectorId().toString(), "wallet-" + wallet.walletId());
		}
		catch (CustodyUnavailableException e) {
			throw e;
		}
		catch (CustodyException e) {
			throw new CustodyException("The provider refused this request");
		}
		return tx.execute(status -> {
			// account row first, as in registerResolve, so the two never wait on each other
			jdbc.sql("SELECT custody_account_id FROM custody_account WHERE collector_id = :c FOR UPDATE")
					.param("c", wallet.collectorId()).query(UUID.class).single();
			WalletRow locked = lock(wallet.walletId());
			if (locked.providerRef() == null) {
				WalletStatus next = locked.status() == WalletStatus.CREATED && answer.status() == WalletStatus.ACTIVE
						? WalletStatus.ACTIVE : locked.status();
				jdbc.sql("""
						UPDATE custodial_wallet SET provider_wallet_ref = :r, wallet_address = :a, wallet_status = :s,
							version = version + 1, updated_at = now() WHERE wallet_id = :w
						""").param("r", answer.providerWalletRef()).param("a", answer.walletAddress())
						.param("s", next.name()).param("w", locked.walletId()).update();
				jdbc.sql("UPDATE custody_account SET provider_account_ref = :r, updated_at = now() "
						+ "WHERE collector_id = :c AND provider_account_ref IS NULL")
						.param("r", answer.providerAccountRef()).param("c", locked.collectorId()).update();
			}
			else if (locked.status() == WalletStatus.CREATED && answer.status() == WalletStatus.ACTIVE) {
				setStatus(locked.walletId(), WalletStatus.ACTIVE);
			}
			return lock(wallet.walletId());
		});
	}

	// ---- status changes ----

	private CustodyWallet change(Operation operation, UUID walletId, String reasonCode, String idempotencyKey) {
		Objects.requireNonNull(walletId, "walletId");
		String key = key(idempotencyKey);
		WalletStatus target = operation.target;
		// transaction 1: validate and store the intent
		WalletRow wallet = tx.execute(status -> {
			WalletRow locked = lockOrNull(walletId);
			if (locked == null) {
				throw new WalletNotFoundException("No such wallet");
			}
			Optional<RequestRow> earlier = request(key);
			if (earlier.isPresent()) {
				RequestRow r = earlier.get();
				if (!operation.name().equals(r.operation()) || !walletId.equals(r.walletId())
						|| !target.name().equals(r.targetStatus())) {
					throw new CustodyException("The idempotency key was already used for another request");
				}
				if ("REFUSED".equals(r.outcome())) {
					throw new CustodyException("The provider refused this request");
				}
				return locked;
			}
			if (!operation.allowsFrom(locked.status())) {
				throw new IllegalWalletTransitionException("The wallet cannot move from " + locked.status() + " to " + target);
			}
			// one change at a time per wallet: another key still driving its change must finish first
			Integer busy = jdbc.sql("SELECT count(*) FROM custody_request WHERE wallet_id = :w AND outcome = 'PENDING' AND idempotency_key <> :k")
					.param("w", walletId).param("k", key).query(Integer.class).single();
			if (busy != null && busy > 0) {
				throw new CustodyUnavailableException("Another change of this wallet is still in progress");
			}
			record(key, operation, locked.collectorId(), walletId, target, reasonCode, "PENDING");
			return locked;
		});
		if ("DONE".equals(outcomeOf(key))) {
			return findWallet(walletId).orElseThrow(() -> new WalletNotFoundException("No such wallet"));
		}
		// provider call, no transaction
		try {
			WalletRow withRefs = wallet.providerRef() == null ? confirm(wallet) : wallet;
			provider.changeStatus(withRefs.providerRef(), target, key);
		}
		catch (CustodyUnavailableException e) {
			throw e; // the intent stays PENDING; the same key retries
		}
		catch (CustodyException e) {
			markOutcome(key, "REFUSED");
			throw new CustodyException("The provider refused this request"); // provider detail stays out of the port
		}
		// transaction 2: record the answer; a wallet that moved on meanwhile ends the request as REFUSED
		CustodyWallet result = tx.execute(status -> {
			WalletRow locked = lock(walletId);
			if (locked.status() != target) {
				if (!operation.allowsFrom(locked.status())) {
					return null;
				}
				setStatus(walletId, target);
			}
			markOutcome(key, "DONE");
			return lock(walletId).toWallet();
		});
		if (result == null) {
			markOutcome(key, "REFUSED");
			throw new IllegalWalletTransitionException("The wallet moved on and can no longer move to " + target);
		}
		return result;
	}

	// ---- helpers ----

	private Optional<RequestRow> request(String key) {
		return jdbc.sql("SELECT request_id, operation, collector_id, wallet_id, target_status, outcome "
				+ "FROM custody_request WHERE idempotency_key = :k").param("k", key)
				.query((rs, n) -> new RequestRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
						rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6)))
				.optional();
	}

	private String outcomeOf(String key) {
		return request(key).map(RequestRow::outcome).orElse("PENDING");
	}

	private void record(String key, Operation operation, UUID collectorId, UUID walletId, WalletStatus target,
			String reasonCode, String outcome) {
		try {
			jdbc.sql("""
					INSERT INTO custody_request (idempotency_key, operation, collector_id, wallet_id, target_status,
						reason_code, outcome) VALUES (:k, :o, :c, :w, :t, :r, :x)
					""").param("k", key).param("o", operation.name()).param("c", collectorId).param("w", walletId)
					.param("t", target == null ? null : target.name()).param("r", reasonCode).param("x", outcome)
					.update();
		}
		catch (DataIntegrityViolationException e) {
			// another caller used the key at the same moment, for a different collector or wallet
			throw new CustodyException("The idempotency key was already used for another request");
		}
	}

	private void markOutcome(String key, String outcome) {
		tx.executeWithoutResult(status -> jdbc
				.sql("UPDATE custody_request SET outcome = :o, updated_at = now() WHERE idempotency_key = :k")
				.param("o", outcome).param("k", key).update());
	}

	private void setStatus(UUID walletId, WalletStatus next) {
		jdbc.sql("UPDATE custodial_wallet SET wallet_status = :s, version = version + 1, updated_at = now() "
				+ "WHERE wallet_id = :w").param("s", next.name()).param("w", walletId).update();
	}

	private WalletRow lock(UUID walletId) {
		WalletRow row = lockOrNull(walletId);
		if (row == null) {
			throw new WalletNotFoundException("No such wallet");
		}
		return row;
	}

	private WalletRow lockOrNull(UUID walletId) {
		return jdbc.sql(WALLET_SELECT + " WHERE w.wallet_id = :id FOR UPDATE OF w").param("id", walletId)
				.query(this::row).optional().orElse(null);
	}

	private WalletRow row(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
		return new WalletRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
				rs.getString(4), WalletStatus.valueOf(rs.getString(5)));
	}

	private static String key(String idempotencyKey) {
		String key = idempotencyKey == null ? "" : idempotencyKey.trim();
		if (key.isEmpty() || key.length() > MAX_KEY_LENGTH) {
			throw new IllegalArgumentException("idempotencyKey must be 1 to " + MAX_KEY_LENGTH + " characters");
		}
		return key;
	}

	private static String reason(String reasonCode) {
		if (reasonCode == null || !REASON_CODE.matcher(reasonCode).matches()) {
			throw new IllegalArgumentException("reasonCode must be a short upper-case code such as COMPLIANCE_HOLD");
		}
		return reasonCode;
	}
}
