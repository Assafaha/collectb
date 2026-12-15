package com.example.collectb.blockchain.model;

import java.util.Objects;
import java.util.UUID;

/**
 * The platform's view of one mint attempt. Chain references are public and appear as they become known: from the
 * moment a transaction is seen ({@code transactionHash}, {@code token}, {@code blockNumber}, {@code logIndex}, which
 * identify the matching {@link ObservedChainEvent}; items of one batch may share a transaction, so match on the
 * hash and the log index). {@code confirmations} counts blocks on top of the transaction and
 * {@code requiredConfirmations} is the configured N (D-03), so progress can be shown; the state is CONFIRMED only at N.
 * {@code failure} is set exactly when the state is FAILED.
 */
public record MintView(UUID adcId, MintState state, TransactionHash transactionHash, TokenRef token,
		Long blockNumber, Integer logIndex, int confirmations, int requiredConfirmations, MintFailure failure) {

	public MintView {
		Objects.requireNonNull(adcId, "adcId");
		Objects.requireNonNull(state, "state");
		if (confirmations < 0 || requiredConfirmations < 1) {
			throw new IllegalArgumentException("confirmations must not be negative and N at least 1");
		}
		if ((state == MintState.FAILED) != (failure != null)) {
			throw new IllegalArgumentException("a failure goes with FAILED, and only with FAILED");
		}
		boolean seen = transactionHash != null;
		if (state == MintState.CONFIRMING || state == MintState.CONFIRMED) {
			if (!seen || token == null || blockNumber == null || logIndex == null) {
				throw new IllegalArgumentException("a seen mint has its transaction, token, block and log index");
			}
		}
		if (state == MintState.CONFIRMED && confirmations < requiredConfirmations) {
			throw new IllegalArgumentException("confirmed means at least the required confirmations");
		}
		if (state == MintState.CONFIRMING && (confirmations < 1 || confirmations >= requiredConfirmations)) {
			throw new IllegalArgumentException("confirming means some, but fewer than the required, confirmations");
		}
		if ((state == MintState.SUBMITTED || state == MintState.REVERTED) && confirmations != 0) {
			throw new IllegalArgumentException("a mint that is not seen has no confirmations");
		}
		if ((blockNumber == null) != (logIndex == null) || blockNumber != null && !seen) {
			throw new IllegalArgumentException("block number and log index come together with a transaction");
		}
		if (blockNumber != null && (blockNumber < 0 || logIndex < 0)) {
			throw new IllegalArgumentException("block number and log index must not be negative");
		}
	}
}
