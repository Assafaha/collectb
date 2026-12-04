package com.example.collectb.adc.service;

import java.util.UUID;

/** No serial is available for the template: the edition is sold out (or every free serial is held by a transaction in flight). */
public class EditionSoldOutException extends RuntimeException {

	public EditionSoldOutException(UUID templateId) {
		super("No edition serial is available for template " + templateId);
	}
}
