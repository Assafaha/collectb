package com.example.collectb.blockchain.model;

import java.util.Objects;

/**
 * One transfer of a set of tokens from one wallet to another, in one transaction: all of them move or none does. It has
 * the lifecycle of a mint ({@link MintState}); the tokens belong to {@code to} only when the state is CONFIRMED.
 */
public record TransferView(String key, MintState state, WalletAddress from, WalletAddress to,
		TransactionHash transactionHash, Long blockNumber, int confirmations, int requiredConfirmations,
		MintFailure failure) {

	public TransferView {
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(from, "from");
		Objects.requireNonNull(to, "to");
		if ((state == MintState.FAILED) != (failure != null)) {
			throw new IllegalArgumentException("a failure is given exactly when the state is FAILED");
		}
		if ((transactionHash == null) != (blockNumber == null)) {
			throw new IllegalArgumentException("a transaction hash and its block come together");
		}
	}
}
