package com.example.collectb.custody.service;

import java.util.Optional;
import java.util.UUID;

import com.example.collectb.custody.model.CustodyWallet;

/**
 * What the platform needs from custody, whoever the provider is (D-03: sandbox adapters first, a real provider after a
 * regulatory review). Only platform types appear here: no provider class, id, address or key material crosses this
 * port, in either direction.
 *
 * <p>Every operation that changes something takes an idempotency key (stable per intent, such as the issuance request
 * id): repeating a call with the same key returns the same result and changes nothing more. A wallet that was just
 * created may still be {@code CREATED} until the provider confirms; callers treat only
 * {@link CustodyWallet#status() ACTIVE} wallets as usable and leave the dependent work pending until then.
 *
 * <p>Not here yet: an actor parameter for audit events (K-05) and a non-secret wallet address for minting (decided
 * with K-02 and the blockchain port); both can be added without changing what exists.
 *
 * <p>Failures are {@link CustodyException}s: {@link CustodyUnavailableException} may be retried, the others are
 * definitive.
 */
public interface CustodyPort {

	/**
	 * Returns the collector's wallet, creating it on the first call (D-05: one platform-managed wallet per collector in
	 * the MVP, shaped so more can be added). Concurrent calls for one collector end with one wallet.
	 *
	 * <p>Rules: a repeated call reconciles with the provider and returns the current status, which is how a wallet
	 * moves from CREATED to ACTIVE (there is no separate confirm call; the issuance retry is the poll). A different key
	 * for a collector who already has a usable wallet returns that wallet. The same key for another collector is a
	 * {@link CustodyException}. A collector whose wallets are all CLOSED gets a new one. The adapter stores its intent
	 * before calling the provider, and the caller must not keep a database transaction open across this call.
	 *
	 * @throws CustodyUnavailableException when the provider cannot be reached or has not decided; retry with the same
	 *         key
	 */
	CustodyWallet resolveOrCreateWallet(UUID collectorId, String idempotencyKey);

	Optional<CustodyWallet> findWallet(UUID walletId);

	/**
	 * The public chain address of an ACTIVE wallet, which is what a mint is sent to (PK-34); empty for a wallet that is
	 * not ACTIVE or unknown. An address is public on-chain and carries no key material; the adapter that turns it into a
	 * blockchain type lives in the platform API, because this context has no sibling dependencies.
	 */
	Optional<String> findActiveWalletAddress(UUID walletId);

	Optional<CustodyWallet> findWalletOfCollector(UUID collectorId);

	/**
	 * Freeze hook: ACTIVE (or a wallet still CREATED, or in recovery) to SUSPENDED. {@code reasonCode} is a short code such as {@code COMPLIANCE_HOLD}, never free
	 * text or personal data.
	 *
	 * @throws WalletNotFoundException when there is no such wallet
	 * @throws IllegalWalletTransitionException when the wallet is SUSPENDED or CLOSED
	 */
	CustodyWallet suspend(UUID walletId, String reasonCode, String idempotencyKey);

	/** SUSPENDED to ACTIVE. */
	CustodyWallet reinstate(UUID walletId, String idempotencyKey);

	/** Recovery hook: SUSPENDED to RECOVERY_PENDING, while the provider works on regaining access. */
	CustodyWallet beginRecovery(UUID walletId, String idempotencyKey);

	/** RECOVERY_PENDING to ACTIVE, once the provider confirms access is regained. */
	CustodyWallet completeRecovery(UUID walletId, String idempotencyKey);

	/** Any non-final status to CLOSED. Final. */
	CustodyWallet closeWallet(UUID walletId, String reasonCode, String idempotencyKey);
}
