package com.example.collectb.custody.service;

/** The wallet's status does not allow the requested change (see {@code WalletStatus}). The wallet is unchanged. */
public class IllegalWalletTransitionException extends CustodyException {

	private static final long serialVersionUID = 1L;

	public IllegalWalletTransitionException(String message) {
		super(message);
	}
}
