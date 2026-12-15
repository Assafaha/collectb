package com.example.collectb.custody.service;

/** No wallet has this id. */
public class WalletNotFoundException extends CustodyException {

	private static final long serialVersionUID = 1L;

	public WalletNotFoundException(String message) {
		super(message);
	}
}
