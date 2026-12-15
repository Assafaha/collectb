package com.example.collectb.blockchain.service;

import java.util.List;
import java.util.UUID;

/**
 * A batch contains ADCs that already have a live mint under another key. Nothing was stored. It may succeed later, once
 * those mints are final (a FAILED mint frees its ADC); until then repeating it fails the same way.
 */
public class MintInFlightException extends BlockchainException {

	private static final long serialVersionUID = 1L;

	private final List<UUID> adcIds;

	public MintInFlightException(List<UUID> adcIds) {
		super("An ADC in the batch already has a mint in flight");
		this.adcIds = List.copyOf(adcIds);
	}

	/** The ADCs that are in flight. */
	public List<UUID> adcIds() {
		return adcIds;
	}
}
