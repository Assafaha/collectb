package com.example.collectb.adc.service;

import java.util.UUID;

/** A card of a sealed pack moves only with its pack (PK-04). */
public class SealedPackAdcTransferException extends RuntimeException {

	public SealedPackAdcTransferException(UUID adcId) {
		super("ADC " + adcId + " is in a sealed pack and cannot change hands on its own");
	}
}
