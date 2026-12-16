package com.example.collectb.commerce.service;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.commerce.model.PayoutBatch;
import com.example.collectb.commerce.model.PayoutLedger;

/**
 * What each delivered sale owes its brand (PK-41). A filled pack accrues the sale's net in two parts, one payable at
 * once and the contract's reserve share later; a refund adds the negative of both. A payout takes the entries that are
 * due from sales whose money is still ours, or that a refund cancels out. Only the mock provider exists, so a payout
 * moves no money.
 */
@Service
public class PayoutLedgerService {

	private static final Logger log = LoggerFactory.getLogger(PayoutLedgerService.class);
	private static final String MOCK_PROVIDER = "mock";

	/** Whether entry {@code e} may be paid once due. A refunded sale pays its entries together, to nothing. */
	private static final String SETTLED_FOR_GOOD = """
			(EXISTS (SELECT 1 FROM brand_payout_accrual r
					WHERE r.transaction_id = e.transaction_id AND r.entry_type = 'REVERSAL')
				OR o.status = 'FULFILLED' AND a.status = 'CAPTURED'
					AND NOT EXISTS (SELECT 1 FROM payment_webhook_event w
							WHERE w.attempt_id = a.attempt_id AND w.outcome = 'CONFLICT'))
			""";

	private static final String ENTRIES = """
			SELECT e.entry_id, e.transaction_id, t.pack_definition_id, s.settled_at, s.gross_amount_minor,
				s.fee_amount_minor, s.net_amount_minor, e.currency, e.entry_type, e.portion, e.amount_minor,
				e.available_at, i.batch_id,
				CASE WHEN i.batch_id IS NOT NULL THEN 'PAID' WHEN e.available_at > now() THEN 'PENDING'
					WHEN """ + SETTLED_FOR_GOOD + """
					THEN 'AVAILABLE' ELSE 'HELD' END AS status,
				e.created_at
			FROM brand_payout_accrual e
			JOIN transaction t ON t.transaction_id = e.transaction_id
			JOIN settlement_record s ON s.transaction_id = e.transaction_id
			JOIN purchase_order o ON o.transaction_id = e.transaction_id
			JOIN payment_attempt a ON a.transaction_id = e.transaction_id
			LEFT JOIN brand_payout_batch_item i ON i.entry_id = e.entry_id
			WHERE e.brand_id = :b
			""";

	@PersistenceContext
	private EntityManager em;

	private final PayoutTermsPort terms;
	private final ObjectProvider<PaymentPort> paymentPort;

	public PayoutLedgerService(PayoutTermsPort terms, ObjectProvider<PaymentPort> paymentPort) {
		this.terms = terms;
		this.paymentPort = paymentPort;
	}

	/** In the transaction that fills the pack: the sale is now owed. Repeating it adds nothing. */
	@Transactional(propagation = Propagation.MANDATORY)
	void accrue(UUID transactionId) {
		Object[] sale = (Object[]) em.createNativeQuery("""
				SELECT t.brand_id, t.brand_terms_id, s.net_amount_minor, s.currency, s.settled_at
				FROM transaction t JOIN settlement_record s ON s.transaction_id = t.transaction_id
				WHERE t.transaction_id = :t
				""").setParameter("t", transactionId).getSingleResult();
		UUID brandId = (UUID) sale[0];
		long net = ((Number) sale[2]).longValue();
		Instant settledAt = instant(sale[4]);
		PayoutTermsPort.Reserve reserve = terms.reserveOf(brandId, (UUID) sale[1]);
		// rounded up, so what is paid early is never more than the contract allows
		long held = (Math.multiplyExact(net, (long) reserve.shareBps()) + 9_999) / 10_000;
		add(transactionId, brandId, "PAYABLE", net - held, (String) sale[3], settledAt);
		add(transactionId, brandId, "RESERVE", held, (String) sale[3],
				settledAt.plus(reserve.days(), ChronoUnit.DAYS));
	}

	private void add(UUID transactionId, UUID brandId, String portion, long amount, String currency,
			Instant availableAt) {
		em.createNativeQuery("""
				INSERT INTO brand_payout_accrual (entry_id, transaction_id, brand_id, entry_type, portion, amount_minor,
					currency, available_at)
				VALUES (gen_random_uuid(), :t, :b, 'ACCRUAL', :p, :m, :c, :at)
				ON CONFLICT (transaction_id, entry_type, portion) DO NOTHING
				""").setParameter("t", transactionId).setParameter("b", brandId).setParameter("p", portion)
				.setParameter("m", amount).setParameter("c", currency).setParameter("at", availableAt).executeUpdate();
	}

	/** In the transaction that records a refund. Nothing to reverse for a sale that was never delivered. */
	@Transactional(propagation = Propagation.MANDATORY)
	void reverse(UUID transactionId) {
		em.createNativeQuery("""
				INSERT INTO brand_payout_accrual (entry_id, transaction_id, brand_id, entry_type, portion, amount_minor,
					currency, available_at)
				SELECT gen_random_uuid(), transaction_id, brand_id, 'REVERSAL', portion, -amount_minor, currency,
					available_at
				FROM brand_payout_accrual WHERE transaction_id = :t AND entry_type = 'ACCRUAL'
				ON CONFLICT (transaction_id, entry_type, portion) DO NOTHING
				""").setParameter("t", transactionId).executeUpdate();
	}

	/** A brand's admin reads their own brand's ledger; a platform admin reads any. */
	@PreAuthorize("hasAuthority('PLATFORM_BRAND:MANAGE') or "
			+ "@brandScopeAuthorizationService.hasBrandRole(authentication, #brandId, 'BRAND_ADMIN')")
	@Transactional(readOnly = true)
	public PayoutLedger ledger(UUID brandId, int page, int size) {
		List<?> totals = em.createNativeQuery("""
				SELECT currency,
					COALESCE(SUM(amount_minor) FILTER (WHERE status = 'PENDING'), 0),
					COALESCE(SUM(amount_minor) FILTER (WHERE status = 'HELD'), 0),
					COALESCE(SUM(amount_minor) FILTER (WHERE status = 'AVAILABLE'), 0),
					COALESCE(SUM(amount_minor) FILTER (WHERE status = 'PAID'), 0),
					COUNT(*)
				FROM (""" + ENTRIES + ") x GROUP BY currency ORDER BY currency").setParameter("b", brandId)
				.getResultList();
		List<?> rows = em.createNativeQuery(ENTRIES + " ORDER BY e.created_at DESC, e.transaction_id, e.entry_type, "
				+ "e.portion").setParameter("b", brandId).setFirstResult(Math.multiplyExact(page, size))
				.setMaxResults(size).getResultList();
		return new PayoutLedger(
				totals.stream().map(Object[].class::cast)
						.map(r -> new PayoutLedger.Totals((String) r[0], number(r[1]), number(r[2]), number(r[3]),
								number(r[4])))
						.toList(),
				rows.stream().map(Object[].class::cast)
						.map(r -> new PayoutLedger.Entry((UUID) r[1], (UUID) r[2], day(r[3]), number(r[4]),
								number(r[5]), number(r[6]), (String) r[7], (String) r[8], (String) r[9],
								number(r[10]), day(r[11]), (String) r[13], (UUID) r[12]))
						.toList(),
				page, size, totals.stream().map(Object[].class::cast).mapToLong(r -> number(r[5])).sum());
	}

	/**
	 * Marks everything due to the brand in one currency as paid, in one batch: its payout currency unless another is
	 * asked for, so that what was sold in a different currency is not stranded. The contract's minimum is in the payout
	 * currency and applies only to it. Repeating a key returns the batch it made. Refunded sales net against the rest,
	 * and a balance below zero waits for later sales.
	 *
	 * @throws PayoutRefusedException no batch was made
	 */
	@PreAuthorize("hasAuthority('PAYOUT:RUN') and @refundStepUpPolicy.hasRecentStepUp(authentication)")
	@Transactional
	public PayoutBatch run(UUID brandId, String currency, String idempotencyKey, UUID adminUserId) {
		em.createNativeQuery("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:k, 0))")
				.setParameter("k", "payout:" + brandId).getSingleResult();
		PayoutBatch earlier = batch(brandId, idempotencyKey);
		if (earlier != null) {
			log.info("Payout replayed batchId={} brandId={} by={}", earlier.batchId(), brandId, adminUserId);
			return earlier;
		}
		PayoutTermsPort.Payout payout = terms.currentPayout(brandId)
				.orElseThrow(() -> refused(PayoutRefusedException.Reason.NO_TERMS, brandId, adminUserId));
		// nothing real can send money yet, so nothing may be marked paid unless the money is pretend too
		PaymentPort provider = paymentPort.getIfAvailable();
		if (provider == null || !MOCK_PROVIDER.equals(provider.providerName())) {
			throw refused(PayoutRefusedException.Reason.NO_PAYOUT_PROVIDER, brandId, adminUserId);
		}
		String paid = currency == null ? payout.currency() : currency;
		// Lock the sales first, skipping any being refunded or reported on right now, then read them in a second
		// statement: it sees whatever committed before the locks, and takes a sale's entries all or none.
		List<?> locked = em.createNativeQuery("""
				SELECT o.transaction_id
				FROM purchase_order o JOIN payment_attempt a ON a.transaction_id = o.transaction_id
				WHERE o.transaction_id IN (SELECT e.transaction_id FROM brand_payout_accrual e
						WHERE e.brand_id = :b AND e.currency = :c AND e.available_at <= now()
							AND NOT EXISTS (SELECT 1 FROM brand_payout_batch_item i WHERE i.entry_id = e.entry_id))
				FOR UPDATE OF o, a SKIP LOCKED
				""").setParameter("b", brandId).setParameter("c", paid).getResultList();
		List<?> due = locked.isEmpty() ? List.of() : em.createNativeQuery("""
				SELECT e.entry_id, e.amount_minor
				FROM brand_payout_accrual e
				JOIN purchase_order o ON o.transaction_id = e.transaction_id
				JOIN payment_attempt a ON a.transaction_id = e.transaction_id
				WHERE e.transaction_id IN (:sales) AND e.available_at <= now()
					AND NOT EXISTS (SELECT 1 FROM brand_payout_batch_item i WHERE i.entry_id = e.entry_id)
					AND """ + SETTLED_FOR_GOOD).setParameter("sales", locked).getResultList();
		long total = due.stream().map(Object[].class::cast).mapToLong(r -> number(r[1])).sum();
		if (total <= 0) {
			throw refused(PayoutRefusedException.Reason.NOTHING_AVAILABLE, brandId, adminUserId);
		}
		if (paid.equals(payout.currency()) && total < payout.minimumMinor()) {
			throw refused(PayoutRefusedException.Reason.BELOW_MINIMUM, brandId, adminUserId);
		}
		UUID batchId = UUID.randomUUID();
		em.createNativeQuery("""
				INSERT INTO brand_payout_batch (batch_id, brand_id, currency, amount_minor, idempotency_key, provider,
					requested_by_user_id, paid_at)
				VALUES (:id, :b, :c, :m, :k, :p, :u, now())
				""").setParameter("id", batchId).setParameter("b", brandId).setParameter("c", paid)
				.setParameter("m", total).setParameter("k", idempotencyKey)
				.setParameter("p", provider.providerName()).setParameter("u", adminUserId).executeUpdate();
		due.stream().map(Object[].class::cast).forEach(r -> em
				.createNativeQuery("INSERT INTO brand_payout_batch_item (entry_id, batch_id) VALUES (:e, :b)")
				.setParameter("e", r[0]).setParameter("b", batchId).executeUpdate());
		log.info("Payout batch batchId={} brandId={} entries={} by={}", batchId, brandId, due.size(), adminUserId);
		return batch(brandId, idempotencyKey);
	}

	private static PayoutRefusedException refused(PayoutRefusedException.Reason reason, UUID brandId, UUID adminUserId) {
		log.info("Payout refused reason={} brandId={} by={}", reason, brandId, adminUserId);
		return new PayoutRefusedException(reason);
	}

	private PayoutBatch batch(UUID brandId, String idempotencyKey) {
		List<?> rows = em.createNativeQuery("""
				SELECT batch_id, currency, amount_minor, paid_at,
					(SELECT COUNT(*) FROM brand_payout_batch_item i WHERE i.batch_id = p.batch_id)
				FROM brand_payout_batch p WHERE brand_id = :b AND idempotency_key = :k
				""").setParameter("b", brandId).setParameter("k", idempotencyKey).getResultList();
		return rows.stream().map(Object[].class::cast).map(r -> new PayoutBatch((UUID) r[0], brandId, (String) r[1],
				number(r[2]), (int) number(r[4]), instant(r[3]))).findFirst().orElse(null);
	}

	/** Brands learn which day a sale happened, not the moment (PK-04). */
	private static Instant day(Object value) {
		return instant(value).truncatedTo(ChronoUnit.DAYS);
	}

	private static long number(Object value) {
		return ((Number) value).longValue();
	}

	private static Instant instant(Object value) {
		if (value instanceof Instant instant) {
			return instant;
		}
		if (value instanceof OffsetDateTime time) {
			return time.toInstant();
		}
		return ((java.sql.Timestamp) value).toInstant();
	}
}
