package com.example.collectb.blockchain.service;

/**
 * The tokens cannot be burned now (one is not minted, is moving, or is already being burned under another key). Nothing
 * was stored under the key; the same key may be tried again later.
 */
public class BurnNotReadyException extends BlockchainException {

	public BurnNotReadyException(String message) {
		super(message);
	}
}
