package com.example.collectb.blockchain.service;

/**
 * The tokens cannot be moved now (one is not minted, is flagged, or is already moving under another key). Nothing was
 * stored under the key; the same key may be tried again later.
 */
public class TransferNotReadyException extends BlockchainException {

	public TransferNotReadyException(String message) {
		super(message);
	}
}
