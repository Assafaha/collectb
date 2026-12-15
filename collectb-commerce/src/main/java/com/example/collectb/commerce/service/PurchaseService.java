package com.example.collectb.commerce.service;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.commerce.entity.CommerceTransaction;
import com.example.collectb.commerce.entity.PaymentAttempt;
import com.example.collectb.commerce.entity.PurchaseOrder;
import com.example.collectb.commerce.model.AttemptStatus;
import com.example.collectb.commerce.model.OrderStatus;
import com.example.collectb.commerce.model.PackMintRequested;
import com.example.collectb.commerce.model.PaymentEventType;
import com.example.collectb.commerce.model.PurchaseConfirmed;
import com.example.collectb.commerce.model.TransactionStatus;
import com.example.collectb.commerce.repository.CommerceTransactionRepository;
import com.example.collectb.commerce.repository.PaymentAttemptRepository;
import com.example.collectb.commerce.repository.PurchaseOrderRepository;
import com.example.collectb.outbox.model.EventType;
import com.example.collectb.outbox.service.OutboxWriter;

/**
 * Takes a held pack from payment to the buyer's ADCs (PK-31): authorize, check again, capture, fill. Money is captured
 * before the pack is filled, so nothing has to be taken back if the capture fails. A provider is only called after the
 * intent is committed and outside any transaction, and everything it says is applied from stored state, so repeated,
 * late and reordered reports are harmless. {@link #recover} finishes what a crash interrupted.
 *
 * <p>Lock order everywhere: the order, the payment attempt, the transaction, the pack, then serials.
 *
 * <p>Internal, with no end-user authorization: the API (PK-50) must take the buyer from the token.
 */
@Service
public class PurchaseService {

	static final EventType PURCHASE_CONFIRMED = new EventType("pack.purchase-confirmed", 1);
	static final EventType MINT_REQUESTED = new EventType("pack.mint-requested", 1);
	/** From this many failed fills, or a capture unconfirmed this long, someone is told. */
	static final int ALERT_AFTER_FILL_ATTEMPTS = 5;
	static final Duration ALERT_AFTER_UNCONFIRMED_CAPTURE = Duration.ofHours(1);

	private static final int RECOVERY_BATCH = 100;
	/**
	 * Fill failures nothing can cure. A failed integrity check is not one: a wrong key causes it too, and it may be
	 * evidence of tampering, so such an order waits for a person.
	 */
	private static final Set<String> NEVER_FILLABLE = Set.of("PACK_NOT_HELD", "SERIAL_NOT_RESERVED");
	private static final Logger log = LoggerFactory.getLogger(PurchaseService.class);

	@PersistenceContext
	private EntityManager em;

	private final PurchaseOrderRepository orders;
	private final PaymentAttemptRepository attempts;
	private final CommerceTransactionRepository transactions;
	private final CheckoutHoldService holds;
	private final PaymentLedgerService ledger;
	private final PaymentEventService events;
	private final ObjectProvider<PaymentPort> paymentPort;
	private final PackInventoryPort inventory;
	private final CheckoutRecheckPort recheck;
	private final OutboxWriter outbox;
	private final TransactionTemplate tx;
	private final PayoutLedgerService payouts;
	private final ObjectProvider<PaymentScreeningPort> screening;

	public PurchaseService(PurchaseOrderRepository orders, PaymentAttemptRepository attempts,
			CommerceTransactionRepository transactions, CheckoutHoldService holds, PaymentLedgerService ledger,
			PaymentEventService events, ObjectProvider<PaymentPort> paymentPort, PackInventoryPort inventory,
			CheckoutRecheckPort recheck, OutboxWriter outbox, TransactionTemplate tx, PayoutLedgerService payouts,
			ObjectProvider<PaymentScreeningPort> screening) {
		this.orders = orders;
		this.attempts = attempts;
		this.transactions = transactions;
		this.holds = holds;
		this.ledger = ledger;
		this.events = events;
		this.paymentPort = paymentPort;
		this.inventory = inventory;
		this.recheck = recheck;
		this.outbox = outbox;
		this.tx = tx;
		this.payouts = payouts;
		this.screening = screening;
	}

	/**
	 * Starts paying a held order. Safe to repeat: there is one sale and one attempt per order.
	 *
	 * @throws OrderNotFoundException unknown, or another buyer's
	 * @throws OrderNotPayableException it ended or its hold ran out
	 * @throws PurchaseNotAllowedException it may no longer be sold, or the brand has no contract terms
	 */
	public HoldOrder pay(UUID orderId, UUID buyerCollectorId) {
		AuthorizeCommand command = tx.execute(status -> openSale(orderId, buyerCollectorId));
		if (command != null) {
			PaymentSubmission submission = paymentPort.getObject().authorize(command);
			tx.executeWithoutResult(status -> ledger.markSubmitted(command.attemptId(), submission.providerRef()));
		}
		return tx.execute(status -> HoldOrder.of(orders.findById(orderId).orElseThrow()));
	}

	/** Null when there is nothing to ask the provider. */
	private AuthorizeCommand openSale(UUID orderId, UUID buyerCollectorId) {
		PurchaseOrder order = orders.lockById(orderId)
				.filter(found -> found.getBuyerCollectorId().equals(buyerCollectorId))
				.orElseThrow(() -> new OrderNotFoundException(orderId));
		if (order.getStatus() == OrderStatus.PAID || order.getStatus() == OrderStatus.FULFILLED) {
			return null;
		}
		if (!order.getStatus().isOpen()) {
			throw new OrderNotPayableException(orderId);
		}
		PaymentAttempt started = order.getTransactionId() == null ? null : attemptOf(order);
		if (started != null && started.getStatus() != AttemptStatus.CREATED) {
			return null;
		}
		// also before asking the provider again after a failed call: no card is held for a sale that cannot happen
		if (!order.getExpiresAt().isAfter(Instant.now())) {
			throw new OrderNotPayableException(orderId);
		}
		if (started != null) {
			requireStillSellable(order);
			return authorization(order, started.getAttemptId());
		}
		if (order.getBrandTermsId() == null || order.getPlatformFeeBps() == null) {
			throw new PurchaseNotAllowedException(orderId);
		}
		requireStillSellable(order);
		// price, brand and fee come from the order's own snapshot, never from the caller
		OpenedSale sale = ledger.open(new NewSale(buyerCollectorId, order.getBrandId(), order.getPackDefinitionId(),
				order.getBrandTermsId(), order.getPriceMinor(), order.getCurrency(), order.getPlatformFeeBps()),
				paymentPort.getObject().providerName());
		order.paymentStarted(sale.transactionId());
		return authorization(order, sale.attemptId());
	}

	private static AuthorizeCommand authorization(PurchaseOrder order, UUID attemptId) {
		return new AuthorizeCommand(attemptId, order.getOrderId(), order.getPriceMinor(), order.getCurrency(),
				"authorize:" + attemptId);
	}

	/**
	 * Applies a provider report and then does what it makes possible. A failure of that second part is left to
	 * {@link #recover}, so the report itself is never refused because of it.
	 */
	public EventResult onProviderEvent(RawProviderEvent raw) {
		PaymentEvent event = paymentPort.getObject().verifyAndParse(raw);
		UUID[] orderId = new UUID[1];
		EventResult result = tx.execute(status -> {
			orderId[0] = orders.findIdByPayment(event.provider(), event.providerRef(), event.merchantReference())
					.orElse(null);
			// the order is locked first, before the attempt
			PurchaseOrder order = orderId[0] == null ? null : orders.lockById(orderId[0]).orElseThrow();
			EventResult handled = events.handle(raw);
			if (order != null) {
				settle(order);
			}
			return handled;
		});
		if (orderId[0] != null) {
			tryAdvance(orderId[0]);
		}
		return result;
	}

	/** Brings the order in line with what is now known about its payment. */
	private void settle(PurchaseOrder order) {
		PaymentAttempt attempt = attemptOf(order);
		CommerceTransaction transaction = transactions.findById(order.getTransactionId()).orElseThrow();
		if (order.getStatus().isOpen()) {
			if (attempt.getStatus() == AttemptStatus.CAPTURED
					&& transaction.getStatus() == TransactionStatus.SETTLED) {
				// an answer that comes after the hold ran out, with no capture ever asked for, is not a sale
				if (order.getCaptureRequestedAt() == null && !order.getExpiresAt().isAfter(Instant.now())) {
					holds.expire(order.getOrderId());
				}
				else {
					order.paid();
				}
			}
			else if (attempt.getStatus() == AttemptStatus.FAILED || attempt.getStatus() == AttemptStatus.VOIDED) {
				holds.fail(order.getOrderId());
			}
			else if (attempt.getStatus() == AttemptStatus.REFUNDED) {
				// refunded before the capture was ever reported: there is no sale
				log.error("ALERT refunded-before-paid orderId={}", order.getOrderId());
				holds.fail(order.getOrderId());
			}
		}
		else if (order.getStatus() == OrderStatus.REFUND_PENDING) {
			if (attempt.getStatus() == AttemptStatus.REFUNDED) {
				order.refunded();
			}
		}
		else if (!order.getStatus().isReleased() && order.getStatus() != OrderStatus.REFUNDED
				&& attempt.getStatus() == AttemptStatus.REFUNDED) {
			log.error("ALERT refunded-after-paid orderId={} status={}", order.getOrderId(), order.getStatus());
		}
		else if (order.getStatus().isReleased() && attempt.getStatus() == AttemptStatus.CAPTURED) {
			log.warn("Money was taken for a hold that had ended, to be returned orderId={}", order.getOrderId());
		}
	}

	/** Finishes what a crash or a provider outage interrupted. Each order on its own. */
	public void recover() {
		Set<UUID> due = new LinkedHashSet<>(orders.findUnfilledIds(Limit.of(RECOVERY_BATCH)));
		due.addAll(orders.findAuthorizedIds(Limit.of(RECOVERY_BATCH)));
		due.addAll(orders.findRefundPendingIds(Limit.of(RECOVERY_BATCH)));
		due.forEach(orderId -> {
			tx.executeWithoutResult(status -> orders.stampRecovery(orderId, Instant.now()));
			tryAdvance(orderId);
		});
	}

	/** {@link #advance}, leaving a failure to {@link #recover}. */
	void tryAdvance(UUID orderId) {
		try {
			advance(orderId);
		}
		catch (RuntimeException ex) {
			// the class only, as for a failed fill: a database message could name a template or serial
			log.error("Could not advance orderId={} error={}", orderId, ex.getClass().getName());
		}
	}

	private record Due(PurchaseOrder order, PaymentAttempt attempt) {
	}

	/** Does the next step the order is ready for. Safe to repeat and to run twice at once. */
	public void advance(UUID orderId) {
		Due due = due(orderId);
		if (due == null) {
			return;
		}
		OrderStatus state = due.order().getStatus();
		boolean authorized = due.attempt().getStatus() == AttemptStatus.AUTHORIZED;
		if (state == OrderStatus.PAID) {
			if (due.order().getFillBlockedReason() == null && due.attempt().getStatus() != AttemptStatus.REFUNDED) {
				fill(due);
			}
			else if (abandon(orderId)) {
				returnMoney(due(orderId));
			}
		}
		else if (state == OrderStatus.REFUND_PENDING) {
			returnMoney(due);
		}
		else if (state == OrderStatus.PAYMENT_PENDING && authorized) {
			capture(orderId);
		}
		else if (state.isReleased() && authorized && !reconcile(orderId)) {
			alertIfStuck("void-unconfirmed", due);
			voidAuthorization(due.attempt());
		}
		else if (state.isReleased() && due.attempt().getStatus() == AttemptStatus.CAPTURED) {
			returnMoney(due);
		}
	}

	/**
	 * Gives up on a paid order that can never be filled, or whose money is already back: its serials are freed and the
	 * money is owed to the buyer.
	 */
	private boolean abandon(UUID orderId) {
		return tx.execute(status -> {
			PurchaseOrder order = orders.lockById(orderId).orElseThrow();
			if (order.getStatus() != OrderStatus.PAID) {
				return false;
			}
			PaymentAttempt attempt = attempts.lockById(attemptOf(order).getAttemptId()).orElseThrow();
			boolean returned = attempt.getStatus() == AttemptStatus.REFUNDED;
			String reason = order.getFillBlockedReason();
			if (!returned && (reason == null || !NEVER_FILLABLE.contains(reason)
					|| attempt.getStatus() != AttemptStatus.CAPTURED)) {
				return false;
			}
			inventory.release(order.getPackId());
			recordSystemRefund(order, attempt, returned ? "PROVIDER_REFUNDED" : reason);
			order.refundUnfilled();
			if (returned) {
				order.refunded();
			}
			log.warn("Paid order given up orderId={} reason={}", orderId, order.getFillBlockedReason());
			return true;
		});
	}

	/** Why the platform itself sends money back: written once per order, before the provider is asked. */
	private void recordSystemRefund(PurchaseOrder order, PaymentAttempt attempt, String reason) {
		em.createNativeQuery("""
				INSERT INTO system_refund (order_id, attempt_id, amount_minor, currency, reason)
				VALUES (:o, :a, :m, :c, :r) ON CONFLICT (order_id) DO NOTHING
				""").setParameter("o", order.getOrderId()).setParameter("a", attempt.getAttemptId())
				.setParameter("m", attempt.getAmountMinor()).setParameter("c", attempt.getCurrency())
				.setParameter("r", reason).executeUpdate();
	}

	/** Someone is told when money has been in the wrong place for long. */
	private void alertIfStuck(String kind, Due due) {
		Instant since = due.order().getUpdatedAt().isAfter(due.attempt().getUpdatedAt()) ? due.order().getUpdatedAt()
				: due.attempt().getUpdatedAt();
		if (since.isBefore(Instant.now().minus(ALERT_AFTER_UNCONFIRMED_CAPTURE))) {
			log.error("ALERT {} orderId={} since={}", kind, due.order().getOrderId(), since);
		}
	}

	private Due due(UUID orderId) {
		return tx.execute(status -> orders.findById(orderId).filter(order -> order.getTransactionId() != null)
				.map(order -> new Due(order, attemptOf(order))).orElse(null));
	}

	private enum Capture {
		GO, AGAIN, EXPIRED, NOTHING
	}

	private void capture(UUID orderId) {
		Capture decision;
		try {
			decision = tx.execute(status -> decideCapture(orderId));
		}
		catch (PurchaseNotAllowedException ex) {
			log.warn("Payment refused before capture orderId={}", orderId);
			if (tx.execute(status -> refuse(orderId))) {
				voidAuthorization(currentAttempt(orderId));
			}
			return;
		}
		if (decision == Capture.EXPIRED) {
			voidAuthorization(currentAttempt(orderId));
		}
		else if (decision == Capture.GO) {
			requestCapture(orderId);
		}
		else if (decision == Capture.AGAIN) {
			// asked before and nothing came: the report may be lost
			if (!reconcile(orderId)) {
				alertIfUnconfirmed(orderId);
				requestCapture(orderId);
			}
			else {
				Due due = due(orderId);
				if (due.order().getStatus() == OrderStatus.PAID) {
					fill(due);
				}
			}
		}
	}

	private void requestCapture(UUID orderId) {
		paymentPort.getObject().capture(operation(currentAttempt(orderId), "capture:"));
	}

	private void alertIfUnconfirmed(UUID orderId) {
		Instant asked = due(orderId).order().getCaptureRequestedAt();
		if (asked != null && asked.isBefore(Instant.now().minus(ALERT_AFTER_UNCONFIRMED_CAPTURE))) {
			log.error("ALERT capture-unconfirmed orderId={} since={}", orderId, asked);
		}
	}

	/**
	 * Asks the provider what became of an authorized payment and applies a final answer.
	 *
	 * @return true when the payment is no longer merely authorized
	 */
	private boolean reconcile(UUID orderId) {
		PaymentAttempt attempt = currentAttempt(orderId);
		PaymentPort.PaymentState state = paymentPort.getObject().lookup(attempt.getProviderRef()).orElse(null);
		if (state == null || state.status() == AttemptStatus.CREATED || state.status() == AttemptStatus.AUTHORIZED) {
			return false;
		}
		if (!state.orderId().equals(orderId) || state.amountMinor() != attempt.getAmountMinor()
				|| !state.currency().equals(attempt.getCurrency())) {
			log.error("ALERT payment-mismatch orderId={}", orderId);
			return false;
		}
		apply(orderId, attempt, attempt.getProviderRef(), state);
		return currentAttempt(orderId).getStatus() != AttemptStatus.AUTHORIZED;
	}

	/** Records a final answer of the provider as if it had reported it, and brings the order in line. */
	void apply(UUID orderId, PaymentAttempt attempt, String providerRef, PaymentPort.PaymentState state) {
		tx.executeWithoutResult(status -> {
			PurchaseOrder order = orders.lockById(orderId).orElseThrow();
			events.reconcile(new PaymentEvent(attempt.getProvider(),
					"lookup:" + attempt.getAttemptId() + ":" + state.status(), providerRef, attempt.getAttemptId(),
					PaymentEventType.valueOf(state.status().name()), state.amountMinor(), state.currency()));
			settle(order);
		});
	}

	/** Ends the hold, unless another worker has meanwhile asked for the capture. */
	private boolean refuse(UUID orderId) {
		PurchaseOrder order = orders.lockById(orderId).orElseThrow();
		if (order.getStatus() != OrderStatus.PAYMENT_PENDING || order.getCaptureRequestedAt() != null) {
			return false;
		}
		holds.fail(orderId);
		return true;
	}

	/** Records the intent to capture, or ends the hold instead. */
	private Capture decideCapture(UUID orderId) {
		PurchaseOrder order = orders.lockById(orderId).orElseThrow();
		if (order.getStatus() != OrderStatus.PAYMENT_PENDING
				|| attemptOf(order).getStatus() != AttemptStatus.AUTHORIZED) {
			return Capture.NOTHING;
		}
		if (order.getCaptureRequestedAt() != null) {
			// repeating it with the same key moves no money twice
			return Capture.AGAIN;
		}
		if (!order.getExpiresAt().isAfter(Instant.now())) {
			holds.expire(orderId);
			return Capture.EXPIRED;
		}
		requireStillSellable(order);
		PaymentScreeningPort screen = screening.getIfAvailable();
		if (screen != null && !screens(screen, order)) {
			log.warn("Payment refused by screening orderId={}", orderId);
			throw new PurchaseNotAllowedException(orderId);
		}
		order.captureRequested();
		return Capture.GO;
	}

	/** A screening that cannot answer is no pass: the payment is refused. */
	private boolean screens(PaymentScreeningPort screen, PurchaseOrder order) {
		try {
			return screen.allows(order.getOrderId(), order.getBuyerCollectorId(), attemptOf(order).getAttemptId());
		}
		catch (RuntimeException ex) {
			log.warn("Payment screening failed, refusing orderId={}", order.getOrderId(), ex);
			return false;
		}
	}

	private void requireStillSellable(PurchaseOrder order) {
		recheck.requireStillSellable(order.getOrderId(), order.getPackId(), order.getBuyerCollectorId(),
				order.getBrandId(), order.getPackDefinitionId());
	}

	private void voidAuthorization(PaymentAttempt attempt) {
		if (attempt.getStatus() == AttemptStatus.AUTHORIZED) {
			paymentPort.getObject().voidAuthorization(operation(attempt, "void:"));
		}
	}

	private static PaymentOperation operation(PaymentAttempt attempt, String key) {
		return new PaymentOperation(attempt.getAttemptId(), attempt.getProviderRef(), attempt.getAmountMinor(),
				attempt.getCurrency(), key + attempt.getAttemptId());
	}

	/** Sends the money back for a voided or undelivered pack: records what the provider already did, or asks it (again). */
	private void returnMoney(Due due) {
		UUID orderId = due.order().getOrderId();
		if (due.attempt().getStatus() != AttemptStatus.CAPTURED) {
			return;
		}
		// before asking: a provider that keeps failing must not silence this
		alertIfStuck("refund-unconfirmed", due);
		PaymentPort.PaymentState state = paymentPort.getObject().lookup(due.attempt().getProviderRef()).orElse(null);
		if (state != null && state.status() == AttemptStatus.REFUNDED) {
			reconcile(orderId);
			return;
		}
		if (due.order().getStatus().isReleased()) {
			tx.executeWithoutResult(status -> recordSystemRefund(due.order(), due.attempt(), "HOLD_ENDED"));
			log.info("Returning money taken for an ended hold orderId={}", orderId);
		}
		// the same key each time, so the money goes back once
		paymentPort.getObject().refund(operation(due.attempt(), "refund:"));
	}

	/** Fills a paid order, after asking the provider whether the money really is there. */
	private void fill(Due due) {
		PurchaseOrder paid = due.order();
		if (paid.getFillBlockedReason() != null) {
			return;
		}
		UUID orderId = paid.getOrderId();
		try {
			boolean confirmed = paymentPort.getObject().lookup(due.attempt().getProviderRef())
					.filter(state -> state.status() == AttemptStatus.CAPTURED && state.orderId().equals(orderId)
							&& state.amountMinor() == paid.getPriceMinor()
							&& state.currency().equals(paid.getCurrency()))
					.isPresent();
			if (!confirmed) {
				fillFailed(orderId, "PAYMENT_NOT_CONFIRMED", false);
				return;
			}
			tx.executeWithoutResult(status -> {
				PurchaseOrder order = orders.lockById(orderId).orElseThrow();
				if (order.getStatus() != OrderStatus.PAID) {
					return;
				}
				// a refund may have landed since the provider was asked
				if (attempts.lockById(due.attempt().getAttemptId()).orElseThrow().getStatus() != AttemptStatus.CAPTURED) {
					throw new PackFillRejectedException("PAYMENT_NOT_CAPTURED", true, null);
				}
				inventory.fill(order.getPackId(), orderId, order.getBuyerCollectorId());
				outbox.append(PURCHASE_CONFIRMED, order.getPackId(), new PurchaseConfirmed(orderId, order.getPackId(),
						order.getBrandId(), order.getPackDefinitionId()));
				outbox.append(MINT_REQUESTED, order.getPackId(), new PackMintRequested(orderId, order.getPackId()));
				order.fulfilled();
				payouts.accrue(order.getTransactionId());
				log.info("Filled pack orderId={}", orderId);
			});
		}
		catch (PackFillRejectedException ex) {
			fillFailed(orderId, ex.reason(), ex.permanent());
		}
		catch (RuntimeException ex) {
			// the class only: a database message could name a template or serial
			log.error("Could not fill orderId={} error={}", orderId, ex.getClass().getName());
			fillFailed(orderId, "ERROR", false);
		}
	}

	private void fillFailed(UUID orderId, String reason, boolean block) {
		tx.executeWithoutResult(status -> {
			PurchaseOrder order = orders.lockById(orderId).orElseThrow();
			if (order.getStatus() != OrderStatus.PAID || order.getFillBlockedReason() != null) {
				return;
			}
			order.fillFailed(reason, block);
			if (block || order.getFillAttempts() >= ALERT_AFTER_FILL_ATTEMPTS) {
				log.error("ALERT paid-order-not-filled orderId={} reason={} attempts={} blocked={}", orderId, reason,
						order.getFillAttempts(), block);
			}
		});
	}

	PaymentAttempt currentAttempt(UUID orderId) {
		return tx.execute(status -> attemptOf(orders.findById(orderId).orElseThrow()));
	}

	private PaymentAttempt attemptOf(PurchaseOrder order) {
		return attempts.findByTransactionId(order.getTransactionId()).orElseThrow();
	}
}
