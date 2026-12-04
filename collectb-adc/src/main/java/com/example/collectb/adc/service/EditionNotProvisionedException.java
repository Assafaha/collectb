package com.example.collectb.adc.service;

import java.util.UUID;

/** The template has neither a serial pool nor a counter, so nothing can be issued from it. */
public class EditionNotProvisionedException extends RuntimeException {

	public EditionNotProvisionedException(UUID templateId) {
		super("Edition serials have not been provisioned for template " + templateId);
	}
}
