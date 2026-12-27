package com.example.collectb.commerce.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.commerce.entity.PaymentAttempt;
import com.example.collectb.commerce.model.AttemptStatus;
import com.example.collectb.commerce.model.ReconciliationReport;
import com.example.collectb.commerce.repository.PurchaseOrderRepository;

/**
 * Compares the provider's records with ours (PK-36), for reports that never came: what the provider says is applied as
 * if it had reported it, and {@link PurchaseService} or {@link TradeService} does what
 * follows. A payment we cannot explain is reported and
 * never touched: it may not be ours. Safe to repeat and to run on several instances. Internal.
 */
@Service
public class PaymentReconciliationService {

	private static final Logger log = LoggerFactory.getLogger(PaymentReconciliationService.class);

	enum Result {
		AGREES, APPLIED, ORPHAN, MISMATCH
	}

	private final PurchaseOrderRepository orders;
	private final PurchaseService purchases;
	private final TradeService trades;
	private final ObjectProvider<PaymentPort> paymentPort;
	private final TransactionTemplate tx;
	private final Duration lookback;

	public PaymentReconciliationService(PurchaseOrderRepository orders, PurchaseService purchases, TradeService trades,
			ObjectProvider<PaymentPort> paymentPort, TransactionTemplate tx,
			@Value("${collectb.commerce.reconciliation.lookback:P8D}") Duration lookback) {
		this.orders = orders;
		this.purchases = purchases;
		this.trades = trades;
		this.paymentPort = paymentPort;
		this.tx = tx;
		this.lookback = lookback;
	}

	public ReconciliationReport run() {
		PaymentPort port = paymentPort.getIfAvailable();
		if (port == null) {
			return new ReconciliationReport(0, 0, 0, 0, 0, false);
		}
		int[] results = new int[Result.values().length];
		int compared = 0;
		boolean failed = false;
		List<PaymentPort.ProviderRecord> records = List.of();
		try {
			records = port.records(Instant.now().minus(lookback));
		}
		catch (RuntimeException ex) {
			log.error("ALERT reconciliation-failed error={}", ex.getClass().getName());
			failed = true;
		}
		for (PaymentPort.ProviderRecord record : records) {
			try {
				results[compare(port, record).ordinal()]++;
				compared++;
			}
			catch (RuntimeException ex) {
				// the class only, as elsewhere: a database message could name a template or serial
				log.error("ALERT reconciliation-failed providerRef={} error={}", record.providerRef(),
						ex.getClass().getName());
				failed = true;
			}
		}
		Instant longAgo = Instant.now().minus(PurchaseService.ALERT_AFTER_UNCONFIRMED_CAPTURE);
		long stuck = orders.countStuck(longAgo) + trades.countStuck(longAgo);
		ReconciliationReport report = new ReconciliationReport(compared, results[Result.APPLIED.ordinal()],
				results[Result.ORPHAN.ordinal()], results[Result.MISMATCH.ordinal()], stuck, failed);
		if (report.needsAttention()) {
			log.error("ALERT reconciliation-unresolved {}", report);
		}
		else {
			log.info("Reconciled {}", report);
		}
		return report;
	}

	private Result compare(PaymentPort port, PaymentPort.ProviderRecord record) {
		if (record.merchantReference() != null && trades.owns(record.merchantReference())) {
			return trades.compare(port, record);
		}
		String provider = port.providerName();
		UUID orderId = tx.execute(status -> orders
				.findIdByPayment(provider, record.providerRef(), record.merchantReference()).orElse(null));
		PaymentAttempt attempt = orderId == null ? null : purchases.currentAttempt(orderId);
		// a second reference for one attempt is a second payment, which no sale of ours asked for
		if (attempt == null
				|| attempt.getProviderRef() != null && !attempt.getProviderRef().equals(record.providerRef())) {
			log.error("ALERT orphan-payment providerRef={}", record.providerRef());
			return Result.ORPHAN;
		}
		PaymentPort.PaymentState state = record.state();
		// nothing to apply yet
		if (state.status() == AttemptStatus.CREATED) {
			return Result.AGREES;
		}
		if (!orderId.equals(state.orderId()) || state.amountMinor() != attempt.getAmountMinor()
				|| !state.currency().equals(attempt.getCurrency())) {
			log.error("ALERT payment-mismatch orderId={}", orderId);
			return Result.MISMATCH;
		}
		if (state.status() == attempt.getStatus()) {
			return Result.AGREES;
		}
		purchases.apply(orderId, attempt, record.providerRef(), state);
		AttemptStatus recorded = purchases.currentAttempt(orderId).getStatus();
		purchases.tryAdvance(orderId);
		if (recorded == state.status()) {
			return Result.APPLIED;
		}
		// the list may be older than what a report has since told us, so ask about this one again
		if (port.lookup(record.providerRef()).map(now -> now.status() == purchases.currentAttempt(orderId).getStatus())
				.orElse(false)) {
			return Result.AGREES;
		}
		log.error("ALERT payment-mismatch orderId={} provider={} recorded={}", orderId, state.status(),
				attempt.getStatus());
		return Result.MISMATCH;
	}
}
