package com.example.collectb.custody.model;

import java.util.Objects;
import java.util.UUID;

/**
 * A custodial wallet as the rest of the platform sees it: the platform's own wallet id, the collector it belongs to and
 * its status. It carries no provider reference, address or key material; those stay inside the adapter.
 */
public record CustodyWallet(UUID walletId, UUID collectorId, WalletStatus status) {

	public CustodyWallet {
		Objects.requireNonNull(walletId, "walletId");
		Objects.requireNonNull(collectorId, "collectorId");
		Objects.requireNonNull(status, "status");
	}
}
