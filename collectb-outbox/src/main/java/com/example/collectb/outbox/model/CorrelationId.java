package com.example.collectb.outbox.model;

import java.util.UUID;

import org.slf4j.MDC;

/**
 * Ties together what one piece of work caused. It lives in the logging context: each web request gets one, a job that
 * records several related events sets its own, and a consumer takes it from the event it handles.
 */
public final class CorrelationId {

	public static final String MDC_KEY = "correlationId";

	private CorrelationId() {
	}

	/** The one of the current work, or a new one that is not remembered. */
	public static UUID currentOrNew() {
		String current = MDC.get(MDC_KEY);
		if (current != null) {
			try {
				return UUID.fromString(current);
			}
			catch (IllegalArgumentException ex) {
				// not ours
			}
		}
		return UUID.randomUUID();
	}
}
