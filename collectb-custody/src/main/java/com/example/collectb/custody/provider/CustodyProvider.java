package com.example.collectb.custody.provider;

import java.util.Optional;

import com.example.collectb.custody.model.WalletStatus;

/**
 * The custody context's side of a custody provider (D-03: sandbox first, a real provider after a regulatory review).
 * The service behind {@code CustodyPort} (K-04) persists its intent, calls this, and records the answer; nothing
 * outside the custody context uses it.
 *
 * <p>Every changing call carries a request key, stable per intent: repeating it returns the first result and changes
 * nothing more. A call that cannot be completed throws {@code CustodyUnavailableException} (retry with the same key)
 * or, when the provider refuses for good, {@code CustodyException}. Messages never carry provider responses.
 */
public interface CustodyProvider {

	/**
	 * Creates the wallet of the account known to the platform as {@code accountKey} (the collector id), opening the
	 * provider account on first use. The wallet may report {@link WalletStatus#CREATED} until the provider has
	 * confirmed it.
	 */
	ProviderWallet createWallet(String accountKey, String requestKey);

	/** The provider's current view, which is how a pending wallet is found to be confirmed. */
	Optional<ProviderWallet> findWallet(String providerWalletRef);

	/** Asks the provider to move the wallet to {@code target}, a move {@link WalletStatus#canMoveTo} allows. */
	ProviderWallet changeStatus(String providerWalletRef, WalletStatus target, String requestKey);
}
