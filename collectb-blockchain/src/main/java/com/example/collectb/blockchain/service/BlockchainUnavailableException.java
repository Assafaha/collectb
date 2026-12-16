package com.example.collectb.blockchain.service;

/**
 * The chain side could not be reached or did not answer in time, so the outcome is unknown. Retry with the same key:
 * if the first call got through, the retry returns its result.
 */
public class BlockchainUnavailableException extends BlockchainException {

	private static final long serialVersionUID = 1L;

	public BlockchainUnavailableException(String message) {
		super(message);
	}
}
