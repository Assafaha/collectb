package com.example.collectb.commerce.service;

import java.util.Optional;
import java.util.UUID;
import com.example.collectb.commerce.model.AttemptStatus;
/**
 * The only way commerce talks to a payment provider. Implementations keep every provider type to themselves, and no
 * card data passes through here.
 *
 * <p>A returned {@link PaymentSubmission} only says the request was accepted: state changes through provider events,
 * which may be late, repeated or out of order. Repeating a call with the same idempotency key must not move money
 * twice.
 *
 * <p>An adapter reports {@code FAILED} only when the payment can no longer succeed, not for a declined try that the
 * buyer may repeat.
 */
public interface PaymentPort {

	/** `orderId`: the one given at authorization. */
	record PaymentState(AttemptStatus status, UUID orderId, long amountMinor, String currency) {
	}

	/** Stored with each attempt and event. */
	String providerName();

	PaymentSubmission authorize(AuthorizeCommand command);

	PaymentSubmission capture(PaymentOperation operation);

	PaymentSubmission voidAuthorization(PaymentOperation operation);

	/** Full refunds only. */
	PaymentSubmission refund(PaymentOperation operation);

	/**
	 * What the provider itself says about a payment, asked before anything is handed over: our own database is not proof
	 * that money arrived. Empty when the provider does not know the reference.
	 */
	Optional<PaymentState> lookup(String providerRef);

	/**
	 * Checks the provider's signature and translates the event.
	 *
	 * @throws InvalidProviderEventException the signature or the content is not acceptable
	 */
	PaymentEvent verifyAndParse(RawProviderEvent event);
}
