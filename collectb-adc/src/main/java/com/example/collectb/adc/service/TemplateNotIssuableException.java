package com.example.collectb.adc.service;

import java.util.UUID;

/** The template cannot be issued from: it does not exist, or it or its collection is not published. */
public class TemplateNotIssuableException extends RuntimeException {

	public enum Reason {
		NOT_FOUND, NOT_PUBLISHED
	}

	private final Reason reason;

	public TemplateNotIssuableException(UUID templateId, Reason reason) {
		super("Template " + templateId + " cannot be issued: " + reason);
		this.reason = reason;
	}

	public Reason getReason() {
		return reason;
	}
}
