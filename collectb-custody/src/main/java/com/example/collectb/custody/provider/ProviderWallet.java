package com.example.collectb.custody.provider;

import java.util.Objects;

import com.example.collectb.custody.model.WalletStatus;

/**
 * What a custody provider reports about one wallet. The references and the address belong to the custody context
 * (tables {@code custody_account} and {@code custodial_wallet}); they never cross {@code CustodyPort}. The address is
 * the public on-chain address; a provider never reports key material.
 */
public record ProviderWallet(String providerAccountRef, String providerWalletRef, String walletAddress,
		WalletStatus status) {

	public ProviderWallet {
		Objects.requireNonNull(providerAccountRef, "providerAccountRef");
		Objects.requireNonNull(providerWalletRef, "providerWalletRef");
		Objects.requireNonNull(walletAddress, "walletAddress");
		Objects.requireNonNull(status, "status");
	}
}
