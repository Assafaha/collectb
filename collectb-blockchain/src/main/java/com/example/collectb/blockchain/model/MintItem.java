package com.example.collectb.blockchain.model;

import java.util.Objects;
import java.util.UUID;

/** One token to mint: the ADC it proves, the public address that receives it and the two immutable hashes (D-04). */
public record MintItem(UUID adcId, WalletAddress wallet, ProofHash issuanceHash, ProofHash passportHash) {

	public MintItem {
		Objects.requireNonNull(adcId, "adcId");
		Objects.requireNonNull(wallet, "wallet");
		Objects.requireNonNull(issuanceHash, "issuanceHash");
		Objects.requireNonNull(passportHash, "passportHash");
	}
}
