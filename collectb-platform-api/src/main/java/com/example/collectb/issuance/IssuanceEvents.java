package com.example.collectb.issuance;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.adc.service.DirectIssuanceService.FailureCode;
import com.example.collectb.adc.service.DirectIssuanceService.Issuance;
import com.example.collectb.outbox.model.EventType;
import com.example.collectb.outbox.service.OutboxWriter;

/**
 * The events of a card issued directly (A-12), written in the transaction that makes the change. There are none like these for
 * a card from a pack: they would say what a sealed pack holds (PK-04).
 */
@Component
class IssuanceEvents {

	static final EventType REQUESTED = new EventType("adc.issuance-requested", 1);
	static final EventType ISSUED = new EventType("adc.issued", 1);
	static final EventType FAILED = new EventType("adc.issuance-failed", 1);
	static final EventType RETRIED = new EventType("adc.issuance-retried", 1);
	static final EventType CANCELLED = new EventType("adc.issuance-cancelled", 1);

	record Card(UUID adcId, UUID brandId, UUID collectorId, UUID templateId) {
	}

	record Attempt(UUID adcId, UUID brandId, int attempt) {
	}

	record FailedAttempt(UUID adcId, UUID brandId, int attempt, String reasonCode) {
	}

	private final OutboxWriter outbox;

	IssuanceEvents(OutboxWriter outbox) {
		this.outbox = outbox;
	}

	void requested(Issuance issuance) {
		outbox.append(REQUESTED, issuance.adcId(), card(issuance));
	}

	void issued(Issuance issuance) {
		outbox.append(ISSUED, issuance.adcId(), card(issuance));
	}

	void cancelled(Issuance issuance) {
		outbox.append(CANCELLED, issuance.adcId(), card(issuance));
	}

	void retried(Issuance issuance) {
		outbox.append(RETRIED, issuance.adcId(), new Attempt(issuance.adcId(), issuance.brandId(), issuance.attempt()));
	}

	void failed(Issuance issuance, FailureCode code) {
		outbox.append(FAILED, issuance.adcId(),
				new FailedAttempt(issuance.adcId(), issuance.brandId(), issuance.attempt(), code.name()));
	}

	private static Card card(Issuance issuance) {
		return new Card(issuance.adcId(), issuance.brandId(), issuance.collectorId(), issuance.templateId());
	}
}
