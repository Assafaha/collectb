package com.example.collectb.blockchain.model;

/**
 * What an observed event says happened. The set grows (registry checkpoints, B-09): consumers must treat
 * {@link #OTHER} and any value they do not know as "ignore, but record".
 */
public enum ChainEventType {
	MINT, TRANSFER, BURN, OTHER
}
