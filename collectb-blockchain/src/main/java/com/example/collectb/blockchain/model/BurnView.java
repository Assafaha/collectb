package com.example.collectb.blockchain.model;

import java.util.Objects;

/**
 * One burn of a set of tokens, in one transaction: all of them are destroyed or none is. It has the lifecycle of a mint
 * ({@link MintState}); the tokens are gone only when the state is CONFIRMED.
 */
public record BurnView(String key, MintState state, TransactionHash transactionHash, Long blockNumber, int confirmations,
		int requiredConfirmations, MintFailure failure) {

	public BurnView {
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(state, "state");
		if ((state == MintState.FAILED) != (failure != null)) {
			throw new IllegalArgumentException("a failure is given exactly when the state is FAILED");
		}
		if ((transactionHash == null) != (blockNumber == null)) {
			throw new IllegalArgumentException("a transaction hash and its block come together");
		}
	}
}
