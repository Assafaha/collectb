package com.example.collectb.commerce.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.commerce.entity.CommerceTransaction;
import com.example.collectb.commerce.entity.PaymentAttempt;
import com.example.collectb.commerce.entity.SettlementRecord;
import com.example.collectb.commerce.model.AttemptStatus;
import com.example.collectb.commerce.model.EventOutcome;
import com.example.collectb.commerce.model.PaymentEventType;
import com.example.collectb.commerce.model.TransactionStatus;
import com.example.collectb.commerce.repository.CommerceTransactionRepository;
import com.example.collectb.commerce.repository.PaymentAttemptRepository;
import com.example.collectb.commerce.repository.PaymentWebhookEventRepository;
import com.example.collectb.commerce.repository.SettlementRecordRepository;

/**
 * Applies provider events. Each is processed once (by provider event id), and what it may change depends on the state
 * already reached, never on timestamps, so late and reordered deliveries are harmless.
 */
@Service
public class PaymentEventService {

	private static final Logger log = LoggerFactory.getLogger(PaymentEventService.class);

	private final ObjectProvider<PaymentPort> paymentPort;
	private final PaymentAttemptRepository attempts;
	private final CommerceTransactionRepository transactions;
	private final SettlementRecordRepository settlements;
	private final PaymentWebhookEventRepository events;

	private final PayoutLedgerService payouts;

	public PaymentEventService(ObjectProvider<PaymentPort> paymentPort, PaymentAttemptRepository attempts,
			CommerceTransactionRepository transactions, SettlementRecordRepository settlements,
			PaymentWebhookEventRepository events, PayoutLedgerService payouts) {
		this.paymentPort = paymentPort;
		this.attempts = attempts;
		this.transactions = transactions;
		this.settlements = settlements;
		this.events = events;
		this.payouts = payouts;
	}

	@Transactional
	public EventResult handle(RawProviderEvent raw) {
		return record(paymentPort.getObject().verifyAndParse(raw), raw.body());
	}

	/**
	 * What the provider answered when asked, applied as if it had reported it, for a report that never came. Only for
	 * the purchase flow: nothing here checks a signature.
	 */
	@Transactional
	EventResult reconcile(PaymentEvent answer) {
		return record(answer, "lookup|" + answer.eventId());
	}

	private EventResult record(PaymentEvent event, String body) {
		PaymentAttempt attempt = lockAttempt(event);
		CommerceTransaction transaction = transactions.lockById(attempt.getTransactionId()).orElseThrow();
		EventOutcome outcome = outcome(event, attempt, transaction);

		int recorded = events.insertIfNew(UUID.randomUUID(), event.provider(), event.eventId(), attempt.getAttemptId(),
				event.type().name(), outcome.name(), event.providerRef(), event.amountMinor(), event.currency(),
				sha256(body));
		if (recorded == 0) {
			return new EventResult(EventOutcome.DUPLICATE, transaction.getTransactionId(), attempt.getAttemptId());
		}
		if (outcome == EventOutcome.APPLIED || lateMoney(event, attempt, transaction)) {
			apply(event, attempt, transaction);
		}
		if (outcome == EventOutcome.CONFLICT) {
			log.warn("Payment event needs reconciliation attemptId={} type={}", attempt.getAttemptId(), event.type());
		}
		else {
			log.info("Payment event attemptId={} type={} outcome={}", attempt.getAttemptId(), event.type(), outcome);
		}
		return new EventResult(outcome, transaction.getTransactionId(), attempt.getAttemptId());
	}

	private PaymentAttempt lockAttempt(PaymentEvent event) {
		return attempts.lockByProviderRef(event.provider(), event.providerRef())
				// the event can arrive before the provider's reference was stored, or while another delivery stores it
				.or(() -> attempts.lockById(event.merchantReference())
						.filter(a -> a.getProvider().equals(event.provider())
								&& (a.getProviderRef() == null || a.getProviderRef().equals(event.providerRef()))))
				.orElseThrow(() -> new UnknownPaymentException("No payment attempt for this event"));
	}

	private static EventOutcome outcome(PaymentEvent event, PaymentAttempt attempt, CommerceTransaction transaction) {
		if (event.amountMinor() != attempt.getAmountMinor() || !event.currency().equals(attempt.getCurrency())) {
			return EventOutcome.CONFLICT;
		}
		AttemptStatus state = attempt.getStatus();
		boolean open = state == AttemptStatus.CREATED || state == AttemptStatus.AUTHORIZED;
		boolean ended = state == AttemptStatus.FAILED || state == AttemptStatus.VOIDED;
		return switch (event.type()) {
			case AUTHORIZED -> state != AttemptStatus.CREATED ? EventOutcome.IGNORED_STALE
					: transaction.isClosed() ? EventOutcome.CONFLICT : EventOutcome.APPLIED;
			case CAPTURED -> ended ? EventOutcome.CONFLICT
					: !open ? EventOutcome.IGNORED_STALE
							: transaction.isClosed() ? EventOutcome.CONFLICT : EventOutcome.APPLIED;
			case FAILED, VOIDED -> open ? EventOutcome.APPLIED
					: ended ? EventOutcome.IGNORED_STALE : EventOutcome.CONFLICT;
			case REFUNDED -> state == AttemptStatus.REFUNDED ? EventOutcome.IGNORED_STALE
					: ended ? EventOutcome.CONFLICT : EventOutcome.APPLIED;
		};
	}

	/**
	 * Money held or taken for a sale that was already closed is a conflict, but the attempt must still say where the
	 * money is, so that it can be voided or refunded. A capture counts even after a failure or void; a late
	 * authorization after one is just an old message.
	 */
	private static boolean lateMoney(PaymentEvent event, PaymentAttempt attempt, CommerceTransaction transaction) {
		boolean open = attempt.getStatus() == AttemptStatus.CREATED || attempt.getStatus() == AttemptStatus.AUTHORIZED;
		boolean ended = attempt.getStatus() == AttemptStatus.FAILED || attempt.getStatus() == AttemptStatus.VOIDED;
		boolean moneyReported = event.type() == PaymentEventType.CAPTURED && (open || ended)
				|| event.type() == PaymentEventType.AUTHORIZED && open;
		return transaction.isClosed() && moneyReported && event.amountMinor() == attempt.getAmountMinor()
				&& event.currency().equals(attempt.getCurrency());
	}

	private void apply(PaymentEvent event, PaymentAttempt attempt, CommerceTransaction transaction) {
		attempt.identifiedAs(event.providerRef());
		attempt.moveTo(AttemptStatus.valueOf(event.type().name()));
		if (transaction.isClosed()) {
			return;
		}
		switch (event.type()) {
			case AUTHORIZED -> transaction.moveTo(TransactionStatus.PAYMENT_PENDING);
			case CAPTURED -> {
				transaction.moveTo(TransactionStatus.SETTLED);
				settlements.save(SettlementRecord.settle(transaction, attempt.getProvider(), attempt.getProviderRef()));
			}
			case FAILED -> transaction.moveTo(TransactionStatus.FAILED);
			case VOIDED -> transaction.moveTo(TransactionStatus.CANCELLED);
			case REFUNDED -> {
				transaction.moveTo(TransactionStatus.SETTLED);
				// a refund implies the capture, even if that event has not arrived yet
				SettlementRecord settlement = settlements.findByTransactionId(transaction.getTransactionId())
						.orElseGet(() -> settlements.save(
								SettlementRecord.settle(transaction, attempt.getProvider(), attempt.getProviderRef())));
				settlement.refunded();
				payouts.reverse(transaction.getTransactionId());
			}
		}
	}

	private static String sha256(String body) {
		try {
			return HexFormat.of()
					.formatHex(MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
