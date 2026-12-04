package com.example.collectb.adc.model;

/**
 * A requested ADC state change is not allowed (illegal edge or a cross-field rule). The ADC is left unchanged.
 * Lives in {@code model} because the entity throws it; a web layer will map it to HTTP 409.
 */
public class AdcTransitionException extends RuntimeException {

	private final AdcStateField field;
	private final String from;
	private final String to;

	public AdcTransitionException(AdcStateField field, Enum<?> from, Enum<?> to, String reason) {
		super(field + " " + from + " -> " + to + " rejected: " + reason);
		this.field = field;
		this.from = from.name();
		this.to = to.name();
	}

	public AdcStateField getField() {
		return field;
	}

	public String getFrom() {
		return from;
	}

	public String getTo() {
		return to;
	}
}
