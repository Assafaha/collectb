package com.example.collectb.commerce.service;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.commerce.model.AttemptStatus;
import com.example.collectb.commerce.model.EventOutcome;
import com.example.collectb.commerce.model.PaymentEventType;
import com.example.collectb.commerce.model.TradeOrder;
import com.example.collectb.commerce.model.TradeOrder.Status;
import com.example.collectb.commerce.service.PaymentPort.PaymentState;

/**
 * Takes a card sold by one collector to another from payment to the buyer (TR-10), by the rules of
 * {@link PurchaseService}: authorize, check again, capture, hand over. The provider is called only after the intent is
 * committed and outside any transaction; what it says is applied from stored state, so repeated, late and reordered
 * reports are harmless. {@link #recover} finishes what a crash interrupted.
 *
 * <p>Lock order: the trade order, the bid and its answers, then what the ADC context locks.
 *
 * <p>Internal, with no end-user authorization: the API must take the buyer from the token.
 */
@Service
public class TradeService {

	private static final Duration ALERT_AFTER = Duration.ofHours(1);
	private static final int RECOVERY_BATCH = 100;
	/** So that nobody can keep other people's cards reserved without ever paying. */
	static final int MAX_UNPAID_A_DAY = 10;
	private static final Logger log = LoggerFactory.getLogger(TradeService.class);

	private final TradeOrderStore trades;
	private final TradeCardPort cards;
	private final ObjectProvider<PaymentPort> paymentPort;
	private final ObjectProvider<PaymentScreeningPort> screening;
	private final TransactionTemplate tx;
	private final Duration heldFor;

	public TradeService(TradeOrderStore trades, TradeCardPort cards, ObjectProvider<PaymentPort> paymentPort,
			ObjectProvider<PaymentScreeningPort> screening, TransactionTemplate tx,
			@Value("${collectb.commerce.trade.hold:PT10M}") Duration heldFor) {
		this.trades = trades;
		this.cards = cards;
		this.paymentPort = paymentPort;
		this.screening = screening;
		this.tx = tx;
		this.heldFor = heldFor;
	}

	/**
	 * Records an agreed sale in the caller's transaction, which has reserved the card for it.
	 *
	 * @throws TradeStateException the buyer left too many sales unpaid today
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public TradeOrder open(NewTrade terms) {
		trades.lockBuyer(terms.buyerCollectorId());
		if (trades.unpaidToday(terms.buyerCollectorId()) >= MAX_UNPAID_A_DAY) {
			throw new TradeStateException("You left too many cards unpaid today. Try again tomorrow.");
		}
		return trades.insert(terms, heldFor);
	}

	@Transactional(readOnly = true)
	public TradeOrder get(UUID tradeId, UUID buyerCollectorId) {
		return own(trades.find(tradeId), buyerCollectorId);
	}

	/**
	 * Starts the payment. Safe to repeat: a trade has one payment.
	 *
	 * @throws TradeStateException it ended, or its time ran out
	 * @throws TradeNotAllowedException one of the two, or the card, may not trade now
	 */
	public TradeOrder pay(UUID tradeId, UUID buyerCollectorId) {
		AuthorizeCommand command = tx.execute(status -> startPayment(tradeId, buyerCollectorId));
		if (command != null) {
			PaymentSubmission submission = paymentPort.getObject().authorize(command);
			tx.executeWithoutResult(status -> {
				trades.lock(tradeId);
				trades.identify(tradeId, submission.providerRef());
			});
		}
		return tx.execute(status -> trades.find(tradeId).orElseThrow());
	}

	/** Null when there is nothing to ask the provider. */
	private AuthorizeCommand startPayment(UUID tradeId, UUID buyerCollectorId) {
		TradeOrder trade = own(trades.lock(tradeId), buyerCollectorId);
		if (trade.status() == Status.PAID || trade.status() == Status.COMPLETED) {
			return null;
		}
		if (!trade.status().isOpen()) {
			throw new TradeStateException("This card is no longer reserved for you.");
		}
		if (trade.payment() != null && trade.payment() != AttemptStatus.CREATED) {
			return null;
		}
		if (isOver(trade)) {
			throw new TradeStateException("The time to pay ran out. Choose the card again.");
		}
		cards.requireStillSellable(trade);
		if (trade.payment() == null) {
			trades.startPayment(tradeId, paymentPort.getObject().providerName());
		}
		// the same key each time, so asking again after a failed call starts no second payment
		return new AuthorizeCommand(trade.attemptId(), tradeId, trade.priceMinor(), trade.currency(),
				"authorize:" + trade.attemptId());
	}

	/** Gives the card up, until its money is being taken. A repeat returns the cancelled trade. */
	public TradeOrder cancel(UUID tradeId, UUID buyerCollectorId) {
		TradeOrder cancelled = tx.execute(status -> {
			TradeOrder trade = own(trades.lock(tradeId), buyerCollectorId);
			if (trade.status() == Status.CANCELLED) {
				return trade;
			}
			if (!trade.status().isOpen() || trade.capturing() != null) {
				throw new TradeStateException("This can no longer be cancelled.");
			}
			return end(trade, Status.CANCELLED);
		});
		tryAdvance(tradeId);
		return cancelled;
	}

	private static TradeOrder own(Optional<TradeOrder> trade, UUID buyerCollectorId) {
		return trade.filter(found -> found.buyerCollectorId().equals(buyerCollectorId))
				.orElseThrow(TradeNotFoundException::new);
	}

	private static boolean isOver(TradeOrder trade) {
		return !trade.expiresAt().isAfter(Instant.now());
	}

	/** Ends a locked, unpaid trade; the card is free again. */
	private TradeOrder end(TradeOrder trade, Status status) {
		trades.moveTo(trade.tradeId(), status);
		cards.release(trade);
		return trades.find(trade.tradeId()).orElseThrow();
	}

	/** Whether this payment belongs to a sale between collectors. */
	boolean owns(UUID attemptId) {
		return Boolean.TRUE.equals(tx.execute(status -> trades.findIdByAttempt(attemptId).isPresent()));
	}

	/** Applies a verified provider report, then does what it makes possible. A failure of that is left to {@link #recover}. */
	EventOutcome onEvent(PaymentEvent event) {
		UUID[] tradeId = new UUID[1];
		EventOutcome outcome = tx.execute(status -> {
			tradeId[0] = trades.findIdByAttempt(event.merchantReference())
					.orElseThrow(() -> new UnknownPaymentException("No trade for this event"));
			return record(trades.lock(tradeId[0]).orElseThrow(), event);
		});
		tryAdvance(tradeId[0]);
		return outcome;
	}

	private EventOutcome record(TradeOrder trade, PaymentEvent event) {
		EventOutcome outcome = outcome(trade, event);
		if (!trades.record(trade.tradeId(), event, outcome)) {
			return EventOutcome.DUPLICATE;
		}
		if (outcome == EventOutcome.CONFLICT) {
			log.warn("Trade payment event needs reconciliation tradeId={} type={}", trade.tradeId(), event.type());
		}
		if (outcome == EventOutcome.APPLIED) {
			trades.identify(trade.tradeId(), event.providerRef());
			trades.payment(trade.tradeId(), AttemptStatus.valueOf(event.type().name()));
			settle(trades.find(trade.tradeId()).orElseThrow());
		}
		return outcome;
	}

	/** What a report may change depends on the state already reached, never on timestamps. */
	private static EventOutcome outcome(TradeOrder trade, PaymentEvent event) {
		AttemptStatus state = trade.payment();
		if (state == null || !event.provider().equals(trade.provider())
				|| trade.providerRef() != null && !trade.providerRef().equals(event.providerRef())
				|| event.amountMinor() != trade.priceMinor() || !event.currency().equals(trade.currency())) {
			return EventOutcome.CONFLICT;
		}
		boolean open = state == AttemptStatus.CREATED || state == AttemptStatus.AUTHORIZED;
		boolean ended = state == AttemptStatus.FAILED || state == AttemptStatus.VOIDED;
		return switch (event.type()) {
			case AUTHORIZED -> state == AttemptStatus.CREATED ? EventOutcome.APPLIED : EventOutcome.IGNORED_STALE;
			// money taken counts even after a failure or void was reported: it has to go back
			case CAPTURED -> open || ended ? EventOutcome.APPLIED : EventOutcome.IGNORED_STALE;
			case FAILED, VOIDED -> open ? EventOutcome.APPLIED
					: ended ? EventOutcome.IGNORED_STALE : EventOutcome.CONFLICT;
			case REFUNDED -> state == AttemptStatus.REFUNDED ? EventOutcome.IGNORED_STALE
					: ended ? EventOutcome.CONFLICT : EventOutcome.APPLIED;
		};
	}

	/** Brings a locked trade in line with what is now known about its payment. */
	private void settle(TradeOrder trade) {
		AttemptStatus payment = trade.payment();
		if (trade.status().isOpen()) {
			switch (payment) {
				case CAPTURED -> {
					// money taken after the time ran out, though we never asked for it, is not a sale
					if (trade.capturing() == null && isOver(trade)) {
						end(trade, Status.EXPIRED);
					}
					else {
						trades.moveTo(trade.tradeId(), Status.PAID);
					}
				}
				case FAILED, VOIDED -> end(trade, Status.FAILED);
				case REFUNDED -> {
					log.error("ALERT trade-refunded-before-paid tradeId={}", trade.tradeId());
					end(trade, Status.FAILED);
				}
				case CREATED, AUTHORIZED -> {
				}
			}
		}
		else if (payment == AttemptStatus.REFUNDED) {
			if (trade.status() == Status.REFUND_PENDING) {
				trades.moveTo(trade.tradeId(), Status.REFUNDED);
			}
			else if (trade.status() == Status.PAID) {
				log.error("ALERT trade-refunded-before-delivery tradeId={}", trade.tradeId());
				end(trade, Status.REFUNDED);
			}
			else if (trade.status() == Status.COMPLETED) {
				// the buyer keeps the card; the seller's proceeds are held, because the money is no longer here
				log.error("ALERT trade-refunded-after-delivery tradeId={}", trade.tradeId());
			}
		}
	}

	/** Ends what ran out of time and finishes what a crash or a provider outage interrupted. Each trade on its own. */
	public void recover() {
		Set<UUID> due = tx.execute(status -> {
			Set<UUID> found = new LinkedHashSet<>(trades.overdue(RECOVERY_BATCH));
			found.addAll(trades.unfinished(RECOVERY_BATCH));
			return found;
		});
		for (UUID tradeId : due) {
			try {
				tx.executeWithoutResult(status -> {
					trades.stampRecovery(tradeId);
					trades.lock(tradeId).filter(trade -> trade.status().isOpen() && trade.capturing() == null)
							.filter(TradeService::isOver).ifPresent(trade -> end(trade, Status.EXPIRED));
				});
			}
			catch (RuntimeException ex) {
				log.error("Could not end tradeId={} error={}", tradeId, ex.getClass().getName());
			}
			tryAdvance(tradeId);
		}
	}

	/** {@link #advance}, leaving a failure to {@link #recover}. */
	private void tryAdvance(UUID tradeId) {
		try {
			advance(tradeId);
		}
		catch (RuntimeException ex) {
			// the class only: a database message could name a card
			log.error("Could not advance tradeId={} error={}", tradeId, ex.getClass().getName());
		}
	}

	/** Does the next steps the trade is ready for. Safe to repeat and to run twice at once. */
	private void advance(UUID tradeId) {
		TradeOrder trade = current(tradeId);
		if (trade.status() == Status.PAYMENT_PENDING && trade.payment() == AttemptStatus.AUTHORIZED) {
			capture(trade);
			trade = current(tradeId);
		}
		if (trade.status() == Status.PAID) {
			alertIfStuck(trade);
			deliver(trade);
			trade = current(tradeId);
		}
		if (trade.status().isReleased() && trade.payment() == AttemptStatus.AUTHORIZED && !askProvider(trade)) {
			alertIfStuck(trade);
			paymentPort.getObject().voidAuthorization(operation(trade, "void:"));
		}
		trade = current(tradeId);
		if ((trade.status().isReleased() || trade.status() == Status.REFUND_PENDING)
				&& trade.payment() == AttemptStatus.CAPTURED && !askProvider(trade)) {
			alertIfStuck(trade);
			// the same key each time, so the money goes back once
			paymentPort.getObject().refund(operation(trade, "refund:"));
		}
	}

	private TradeOrder current(UUID tradeId) {
		return tx.execute(status -> trades.find(tradeId).orElseThrow());
	}

	private void capture(TradeOrder trade) {
		boolean asked = trade.capturing() != null;
		// asked before and nothing came: the report may be lost
		if (asked && askProvider(trade)) {
			return;
		}
		if (asked) {
			alertIfStuck(trade);
		}
		boolean go;
		try {
			go = Boolean.TRUE.equals(tx.execute(status -> decideCapture(trade.tradeId())));
		}
		catch (TradeNotAllowedException ex) {
			log.warn("Trade refused before capture tradeId={} reason={}", trade.tradeId(), ex.reason());
			tx.executeWithoutResult(status -> trades.lock(trade.tradeId())
					.filter(now -> now.status() == Status.PAYMENT_PENDING && now.capturing() == null)
					.ifPresent(now -> end(now, Status.FAILED)));
			return;
		}
		if (go) {
			paymentPort.getObject().capture(operation(trade, "capture:"));
		}
	}

	/** Records the intent to take the money, or ends the trade instead. Repeating the call moves no money twice. */
	private boolean decideCapture(UUID tradeId) {
		TradeOrder trade = trades.lock(tradeId).orElseThrow();
		if (trade.status() != Status.PAYMENT_PENDING || trade.payment() != AttemptStatus.AUTHORIZED) {
			return false;
		}
		if (trade.capturing() != null) {
			return true;
		}
		if (isOver(trade)) {
			end(trade, Status.EXPIRED);
			return false;
		}
		cards.requireStillSellable(trade);
		PaymentScreeningPort screen = screening.getIfAvailable();
		if (screen != null && !screens(screen, trade)) {
			throw new TradeNotAllowedException("SCREENING");
		}
		trades.captureRequested(tradeId);
		return true;
	}

	/** A screening that cannot answer is no pass: the payment is refused. */
	private static boolean screens(PaymentScreeningPort screen, TradeOrder trade) {
		try {
			return screen.allows(trade.tradeId(), trade.buyerCollectorId(), trade.attemptId());
		}
		catch (RuntimeException ex) {
			log.warn("Payment screening failed, refusing tradeId={}", trade.tradeId(), ex);
			return false;
		}
	}

	/** Hands the card over, after asking the provider whether the money really is there. */
	private void deliver(TradeOrder paid) {
		PaymentState state = paymentPort.getObject().lookup(paid.providerRef()).orElse(null);
		if (state == null || !matches(paid, state) || state.status() != AttemptStatus.CAPTURED) {
			log.error("ALERT trade-payment-not-confirmed tradeId={}", paid.tradeId());
			if (state != null) {
				apply(paid, paid.providerRef(), state);
			}
			return;
		}
		try {
			tx.executeWithoutResult(status -> {
				TradeOrder trade = trades.lock(paid.tradeId()).orElseThrow();
				// a refund may have landed since the provider was asked
				if (trade.status() != Status.PAID || trade.payment() != AttemptStatus.CAPTURED) {
					return;
				}
				cards.deliver(trade);
				trades.moveTo(trade.tradeId(), Status.COMPLETED);
				log.info("Trade completed tradeId={}", trade.tradeId());
			});
		}
		catch (TradeNotAllowedException ex) {
			log.warn("Paid trade cannot be delivered, refunding tradeId={} reason={}", paid.tradeId(), ex.reason());
			tx.executeWithoutResult(status -> trades.lock(paid.tradeId())
					.filter(trade -> trade.status() == Status.PAID).ifPresent(trade -> {
						trades.refundFor(trade.tradeId(), ex.reason());
						cards.release(trade);
					}));
		}
	}

	/**
	 * Asks the provider what became of a payment and applies the answer.
	 *
	 * @return whether it is no longer in the state we knew
	 */
	private boolean askProvider(TradeOrder trade) {
		PaymentState state = paymentPort.getObject().lookup(trade.providerRef()).orElse(null);
		if (state == null || state.status() == trade.payment()) {
			return false;
		}
		apply(trade, trade.providerRef(), state);
		return current(trade.tradeId()).payment() != trade.payment();
	}

	/** Records the provider's own answer as if it had reported it. One that is not about this payment is only alerted. */
	private void apply(TradeOrder trade, String providerRef, PaymentState state) {
		if (!matches(trade, state)) {
			log.error("ALERT payment-mismatch tradeId={}", trade.tradeId());
			return;
		}
		if (state.status() == AttemptStatus.CREATED) {
			return;
		}
		tx.executeWithoutResult(status -> record(trades.lock(trade.tradeId()).orElseThrow(),
				new PaymentEvent(trade.provider(), "lookup:" + trade.attemptId() + ":" + state.status(), providerRef,
						trade.attemptId(), PaymentEventType.valueOf(state.status().name()), state.amountMinor(),
						state.currency())));
	}

	private static boolean matches(TradeOrder trade, PaymentState state) {
		return trade.tradeId().equals(state.orderId()) && trade.priceMinor() == state.amountMinor()
				&& trade.currency().equals(state.currency());
	}

	/** Compares one payment of the provider's list with ours (PK-36). */
	PaymentReconciliationService.Result compare(PaymentPort port, PaymentPort.ProviderRecord record) {
		TradeOrder trade = tx.execute(status -> trades.findIdByAttempt(record.merchantReference())
				.flatMap(trades::find).orElseThrow());
		// a second reference for one payment is a second payment, which no trade asked for
		if (trade.payment() == null || !port.providerName().equals(trade.provider())
				|| trade.providerRef() != null && !trade.providerRef().equals(record.providerRef())) {
			log.error("ALERT orphan-payment providerRef={}", record.providerRef());
			return PaymentReconciliationService.Result.ORPHAN;
		}
		PaymentState state = record.state();
		if (!matches(trade, state)) {
			log.error("ALERT payment-mismatch tradeId={}", trade.tradeId());
			return PaymentReconciliationService.Result.MISMATCH;
		}
		if (state.status() == AttemptStatus.CREATED || state.status() == trade.payment()) {
			return PaymentReconciliationService.Result.AGREES;
		}
		apply(trade, record.providerRef(), state);
		boolean applied = current(trade.tradeId()).payment() == state.status();
		tryAdvance(trade.tradeId());
		if (applied) {
			return PaymentReconciliationService.Result.APPLIED;
		}
		// the list may be older than what a report has since told us, so ask about this one again
		if (port.lookup(record.providerRef()).map(now -> now.status() == current(trade.tradeId()).payment())
				.orElse(false)) {
			return PaymentReconciliationService.Result.AGREES;
		}
		log.error("ALERT payment-mismatch tradeId={} provider={} recorded={}", trade.tradeId(), state.status(),
				trade.payment());
		return PaymentReconciliationService.Result.MISMATCH;
	}

	/** Someone is told when money, or a card that is paid for, has been in the wrong place for long. */
	long countStuck(Instant before) {
		return tx.execute(status -> trades.countStuck(before));
	}

	private static void alertIfStuck(TradeOrder trade) {
		if (trade.updatedAt().isBefore(Instant.now().minus(ALERT_AFTER))) {
			log.error("ALERT trade-stuck tradeId={} status={} payment={} since={}", trade.tradeId(), trade.status(),
					trade.payment(), trade.updatedAt());
		}
	}

	private static PaymentOperation operation(TradeOrder trade, String key) {
		return new PaymentOperation(trade.attemptId(), trade.providerRef(), trade.priceMinor(), trade.currency(),
				key + trade.attemptId());
	}
}
