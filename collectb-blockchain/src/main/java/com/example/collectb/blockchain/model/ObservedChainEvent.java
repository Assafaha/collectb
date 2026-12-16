package com.example.collectb.blockchain.model;

import java.util.Objects;

/**
 * A normalized event seen on-chain, independent of any request. {@code (transactionHash, logIndex)} identifies it, so
 * a transaction that emits several events cannot be counted twice and a redelivery is recognizable. {@code from} is
 * null for a mint (and is rejected otherwise absent), {@code to} is null for a burn. {@code confirmations} counts
 * blocks on top of it; the state is CONFIRMED only at the required N (D-03). {@code token} may be null for
 * {@link ChainEventType#OTHER}.
 */
public record ObservedChainEvent(ChainEventType type, TransactionHash transactionHash, long blockNumber, int logIndex,
		TokenRef token, WalletAddress from, WalletAddress to, int confirmations, ChainEventState state) {

	public ObservedChainEvent {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(transactionHash, "transactionHash");
		Objects.requireNonNull(state, "state");
		if (blockNumber < 0 || logIndex < 0 || confirmations < 0) {
			throw new IllegalArgumentException("block number, log index and confirmations must not be negative");
		}
		if (type != ChainEventType.OTHER) {
			Objects.requireNonNull(token, "token");
		}
		switch (type) {
			case MINT -> require(from == null && to != null, "a mint has a recipient and no sender");
			case BURN -> require(from != null && to == null, "a burn has a sender and no recipient");
			case TRANSFER -> require(from != null && to != null, "a transfer has a sender and a recipient");
			case OTHER -> { }
		}
	}

	private static void require(boolean condition, String message) {
		if (!condition) {
			throw new IllegalArgumentException(message);
		}
	}
}
