package com.example.collectb.blockchain.model;

/** Why a mint ended FAILED. A fixed catalogue, so callers can switch on it; never free text from a provider. */
public enum MintFailure {
	/** The chain side or the contract refused the request. A new attempt with the same content will be refused too. */
	REJECTED,
	/** No confirmation arrived within the adapter's limit and no transaction can still appear. */
	EXPIRED,
	/** The contract call failed on-chain. */
	CONTRACT_ERROR,
	/** Anything else; check the adapter's records. */
	UNKNOWN
}
