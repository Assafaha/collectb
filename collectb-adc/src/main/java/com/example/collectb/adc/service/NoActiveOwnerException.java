package com.example.collectb.adc.service;

import java.util.UUID;

/** The ADC has no open ownership interval to close or transfer from. */
public class NoActiveOwnerException extends RuntimeException {

	public NoActiveOwnerException(UUID adcId) {
		super("ADC " + adcId + " has no active owner");
	}
}
