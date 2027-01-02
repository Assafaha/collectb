package com.example.collectb.blockchain.model;

import java.util.Objects;

/** One token to burn and the wallet on record as holding it. */
public record BurnItem(TokenRef token, WalletAddress owner) {

	public BurnItem {
		Objects.requireNonNull(token, "token");
		Objects.requireNonNull(owner, "owner");
	}
}
