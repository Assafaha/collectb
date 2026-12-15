package com.example.collectb.blockchain.service;

/** A blockchain operation failed definitively: do not retry the same call. */
public class BlockchainException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public BlockchainException(String message) {
		super(message);
	}
}
