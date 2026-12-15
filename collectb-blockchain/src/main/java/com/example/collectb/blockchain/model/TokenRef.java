package com.example.collectb.blockchain.model;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The public identity of a token: the chain, the contract and the token id (an unsigned decimal number). Contract and
 * token id together are unique only per chain, and a later registry contract (B-09) is a different contract.
 */
public record TokenRef(String chain, WalletAddress contract, String tokenId) {

	private static final Pattern CHAIN = Pattern.compile("[a-z0-9][a-z0-9-]{1,39}");
	private static final Pattern TOKEN_ID = Pattern.compile("0|[1-9][0-9]{0,77}");

	public TokenRef {
		Objects.requireNonNull(chain, "chain");
		Objects.requireNonNull(contract, "contract");
		Objects.requireNonNull(tokenId, "tokenId");
		if (!CHAIN.matcher(chain).matches()) {
			throw new IllegalArgumentException("chain is a short lower-case name such as polygon-amoy");
		}
		if (!TOKEN_ID.matcher(tokenId).matches()) {
			throw new IllegalArgumentException("token id is an unsigned decimal number");
		}
	}
}
