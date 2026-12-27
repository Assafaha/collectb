package com.example.collectb.commerce.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.commerce.model.SellerPayout;

/**
 * What collectors earned by selling cards (TR-12): the price less the card charge, theirs to withdraw as soon as the
 * sale is complete (owner decision, 2026-12-27). A sale whose money went back, or about which the provider said
 * something we cannot explain, is held for a person. Only the mock provider exists, so no money moves.
 *
 * <p>Internal, with no end-user authorization: the caller passes the authenticated collector and checks the account.
 */
@Service
public class SellerProceedsService {

	private static final Logger log = LoggerFactory.getLogger(SellerProceedsService.class);
	private static final String MOCK_PROVIDER = "mock";
	private static final String CURRENCY = "USD";
	private static final int LIST_LIMIT = 100;

	private static final String UNPAID = """
			FROM trade_order t WHERE t.seller_collector_id = :c AND t.currency = :cur AND t.status = 'COMPLETED'
				AND NOT EXISTS (SELECT 1 FROM seller_payout_item i WHERE i.trade_id = t.trade_id)
			""";
	private static final String IS_SETTLED = """
			(t.payment_status = 'CAPTURED' AND NOT EXISTS (SELECT 1 FROM trade_payment_event e
				WHERE e.trade_id = t.trade_id AND e.outcome = 'CONFLICT'))
			""";

	/** @param heldMinor from sales that need a person's look first */
	public record Proceeds(long availableMinor, long heldMinor, String currency, List<SellerPayout> payouts) {
	}

	private final JdbcClient jdbc;
	private final ObjectProvider<PaymentPort> paymentPort;

	public SellerProceedsService(JdbcClient jdbc, ObjectProvider<PaymentPort> paymentPort) {
		this.jdbc = jdbc;
		this.paymentPort = paymentPort;
	}

	@Transactional(readOnly = true)
	public Proceeds of(UUID collectorId) {
		List<SellerPayout> payouts = jdbc.sql("""
				SELECT payout_id, amount_minor, currency, created_at FROM seller_payout WHERE collector_id = :c
				ORDER BY created_at DESC, payout_id LIMIT :n
				""").param("c", collectorId).param("n", LIST_LIMIT).query(SellerProceedsService::payout).list();
		return jdbc.sql("SELECT coalesce(sum(t.price_minor - t.charge_minor) FILTER (WHERE " + IS_SETTLED + "), 0), "
				+ "coalesce(sum(t.price_minor - t.charge_minor) FILTER (WHERE NOT " + IS_SETTLED + "), 0) " + UNPAID)
				.param("c", collectorId).param("cur", CURRENCY)
				.query((r, n) -> new Proceeds(r.getLong(1), r.getLong(2), CURRENCY, payouts)).single();
	}

	/**
	 * Sends the seller everything available. Repeating a key returns the payout it made.
	 *
	 * @throws NoSellerPayoutException nothing is available, or nothing can send money yet
	 */
	@Transactional
	public SellerPayout withdraw(UUID collectorId, String idempotencyKey) {
		jdbc.sql("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:k, 0))").param("k", "seller-payout:" + collectorId)
				.query(Integer.class).single();
		Optional<SellerPayout> earlier = find(collectorId, idempotencyKey);
		if (earlier.isPresent()) {
			return earlier.get();
		}
		PaymentPort provider = paymentPort.getIfAvailable();
		if (provider == null || !MOCK_PROVIDER.equals(provider.providerName())) {
			throw new NoSellerPayoutException("Withdrawals are not available yet.");
		}
		// Lock first, then read in a second statement: it sees a refund that committed before the locks.
		List<UUID> locked = jdbc.sql("SELECT t.trade_id " + UNPAID + " FOR UPDATE OF t SKIP LOCKED")
				.param("c", collectorId).param("cur", CURRENCY).query(UUID.class).list();
		List<Due> due = locked.isEmpty() ? List.of()
				: jdbc.sql("SELECT t.trade_id, t.price_minor - t.charge_minor FROM trade_order t WHERE t.trade_id IN (:ids) AND "
						+ IS_SETTLED).param("ids", locked)
						.query((r, n) -> new Due(r.getObject(1, UUID.class), r.getLong(2))).list();
		if (due.isEmpty()) {
			throw new NoSellerPayoutException("There is nothing to withdraw.");
		}
		UUID payoutId = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO seller_payout (payout_id, collector_id, amount_minor, currency, provider, idempotency_key)
				VALUES (:id, :c, :m, :cur, :p, :k)
				""").param("id", payoutId).param("c", collectorId).param("m", due.stream().mapToLong(Due::amount).sum())
				.param("cur", CURRENCY).param("p", provider.providerName()).param("k", idempotencyKey).update();
		due.forEach(sale -> jdbc.sql("INSERT INTO seller_payout_item (trade_id, payout_id) VALUES (:t, :p)")
				.param("t", sale.tradeId()).param("p", payoutId).update());
		log.info("Seller payout payoutId={} sales={}", payoutId, due.size());
		return find(collectorId, idempotencyKey).orElseThrow();
	}

	private record Due(UUID tradeId, long amount) {
	}

	private Optional<SellerPayout> find(UUID collectorId, String idempotencyKey) {
		return jdbc.sql("""
				SELECT payout_id, amount_minor, currency, created_at FROM seller_payout
				WHERE collector_id = :c AND idempotency_key = :k
				""").param("c", collectorId).param("k", idempotencyKey).query(SellerProceedsService::payout).optional();
	}

	private static SellerPayout payout(ResultSet r, int n) throws SQLException {
		return new SellerPayout(r.getObject(1, UUID.class), r.getLong(2), r.getString(3),
				r.getObject(4, OffsetDateTime.class).toInstant());
	}
}
