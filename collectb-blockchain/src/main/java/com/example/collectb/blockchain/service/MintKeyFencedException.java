package com.example.collectb.blockchain.service;

/** The key was fenced with {@link BlockchainPort#fenceMintKey}: nothing was or will be submitted under it. */
public class MintKeyFencedException extends IdempotencyConflictException {

	private static final long serialVersionUID = 1L;

	public MintKeyFencedException() {
		super("The key is fenced: nothing can be submitted under it");
	}
}
