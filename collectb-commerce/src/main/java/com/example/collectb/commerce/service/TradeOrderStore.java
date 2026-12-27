package com.example.collectb.commerce.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.example.collectb.commerce.model.AttemptStatus;
import com.example.collectb.commerce.model.EventOutcome;
import com.example.collectb.commerce.model.TradeOrder;
import com.example.collectb.commerce.model.TradeOrder.Status;

/** The {@code trade_order} and {@code trade_payment_event} tables. Every change needs the row lock of {@link #lock}. */
@Repository
class TradeOrderStore {

	private static final String SELECT = "SELECT * FROM trade_order ";

	private final JdbcClient jdbc;

	TradeOrderStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	TradeOrder insert(NewTrade terms, Duration heldFor) {
		jdbc.sql("""
				INSERT INTO trade_order (trade_id, answer_id, buyer_collector_id, seller_collector_id, adc_id, price_minor,
					charge_minor, currency, attempt_id, created_at, expires_at, updated_at)
				VALUES (:id, :answer, :buyer, :seller, :adc, :price, :charge, :currency, :attempt, :now, :until, :now)
				""").param("id", terms.tradeId()).param("answer", terms.answerId()).param("buyer", terms.buyerCollectorId())
				.param("seller", terms.sellerCollectorId()).param("adc", terms.adcId())
				.param("price", terms.priceMinor()).param("charge", terms.chargeMinor())
				.param("currency", terms.currency()).param("attempt", UUID.randomUUID()).param("now", at(Instant.now()))
				.param("until", at(Instant.now().plus(heldFor))).update();
		return find(terms.tradeId()).orElseThrow();
	}

	/** Serializes one buyer's new sales until the transaction ends. */
	void lockBuyer(UUID buyerCollectorId) {
		jdbc.sql("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key, 0))")
				.param("key", "trade:" + buyerCollectorId).query(Integer.class).single();
	}

	/** The buyer's sales of the last 24 hours that are not paid, running ones and declined payments included. */
	int unpaidToday(UUID buyerCollectorId) {
		return jdbc.sql("""
				SELECT count(*) FROM trade_order WHERE buyer_collector_id = :b
					AND (status IN ('RESERVED', 'PAYMENT_PENDING', 'EXPIRED', 'CANCELLED')
						OR status = 'FAILED' AND payment_status = 'FAILED') AND created_at > now() - interval '24 hours'
				""").param("b", buyerCollectorId).query(Integer.class).single();
	}

	Optional<TradeOrder> find(UUID tradeId) {
		return jdbc.sql(SELECT + "WHERE trade_id = :t").param("t", tradeId).query(TradeOrderStore::trade).optional();
	}

	/** Two steps: the state must be read after the lock is held, not before waiting for it. */
	Optional<TradeOrder> lock(UUID tradeId) {
		jdbc.sql("SELECT 1 FROM trade_order WHERE trade_id = :t FOR UPDATE").param("t", tradeId).query(Integer.class)
				.optional();
		return find(tradeId);
	}

	Optional<UUID> findIdByAttempt(UUID attemptId) {
		return jdbc.sql("SELECT trade_id FROM trade_order WHERE attempt_id = :a").param("a", attemptId)
				.query(UUID.class).optional();
	}

	void startPayment(UUID tradeId, String provider) {
		change(tradeId, "status = 'PAYMENT_PENDING', payment_status = 'CREATED', provider = :v", provider);
	}

	void identify(UUID tradeId, String providerRef) {
		change(tradeId, "provider_ref = coalesce(provider_ref, :v)", providerRef);
	}

	void payment(UUID tradeId, AttemptStatus status) {
		change(tradeId, "payment_status = :v", status.name());
	}

	void captureRequested(UUID tradeId) {
		jdbc.sql("UPDATE trade_order SET capture_requested_at = now(), updated_at = now() WHERE trade_id = :t")
				.param("t", tradeId).update();
	}

	void moveTo(UUID tradeId, Status status) {
		change(tradeId, "completed_at = CASE WHEN CAST(:v AS varchar) = 'COMPLETED' THEN clock_timestamp() END, status = :v",
				status.name());
	}

	void refundFor(UUID tradeId, String reason) {
		change(tradeId, "status = 'REFUND_PENDING', refund_reason = :v", reason);
	}

	private void change(UUID tradeId, String set, String value) {
		jdbc.sql("UPDATE trade_order SET " + set + ", updated_at = now() WHERE trade_id = :t").param("t", tradeId)
				.param("v", value).update();
	}

	/** @return false when this report was recorded before */
	boolean record(UUID tradeId, PaymentEvent event, EventOutcome outcome) {
		return jdbc.sql("""
				INSERT INTO trade_payment_event (provider, event_id, trade_id, event_type, outcome, provider_ref,
					amount_minor, currency)
				VALUES (:p, :e, :t, :type, :o, :r, :a, :c) ON CONFLICT DO NOTHING
				""").param("p", event.provider()).param("e", event.eventId()).param("t", tradeId)
				.param("type", event.type().name()).param("o", outcome.name()).param("r", event.providerRef())
				.param("a", event.amountMinor()).param("c", event.currency()).update() == 1;
	}

	/** Unpaid sales whose time is up. One whose money is being taken waits for the provider's answer. */
	List<UUID> overdue(int limit) {
		return jdbc.sql("""
				SELECT trade_id FROM trade_order WHERE status IN ('RESERVED', 'PAYMENT_PENDING') AND expires_at <= now()
					AND capture_requested_at IS NULL ORDER BY expires_at LIMIT :n
				""").param("n", limit).query(UUID.class).list();
	}

	/** Sales with a next step that nobody is waiting for, least recently tried first. */
	List<UUID> unfinished(int limit) {
		return jdbc.sql("""
				SELECT trade_id FROM trade_order
				WHERE status IN ('PAID', 'REFUND_PENDING') OR status = 'PAYMENT_PENDING' AND payment_status = 'AUTHORIZED'
					OR status IN ('EXPIRED', 'FAILED', 'CANCELLED') AND payment_status IN ('AUTHORIZED', 'CAPTURED')
				ORDER BY recovered_at NULLS FIRST LIMIT :n
				""").param("n", limit).query(UUID.class).list();
	}

	/**
	 * Sales whose money or card has not reached where it belongs since before then, and every delivered sale the provider
	 * has since refunded.
	 */
	long countStuck(Instant before) {
		return jdbc.sql("""
				SELECT count(*) FROM trade_order
				WHERE status = 'COMPLETED' AND payment_status = 'REFUNDED'
					OR updated_at < :before AND (status IN ('PAID', 'REFUND_PENDING')
						OR status = 'PAYMENT_PENDING' AND capture_requested_at IS NOT NULL
						OR status IN ('EXPIRED', 'FAILED', 'CANCELLED') AND payment_status IN ('AUTHORIZED', 'CAPTURED'))
				""").param("before", at(before)).query(Long.class).single();
	}

	void stampRecovery(UUID tradeId) {
		jdbc.sql("UPDATE trade_order SET recovered_at = now() WHERE trade_id = :t").param("t", tradeId).update();
	}

	private static TradeOrder trade(ResultSet r, int n) throws SQLException {
		String payment = r.getString("payment_status");
		return new TradeOrder(r.getObject("trade_id", UUID.class), r.getObject("answer_id", UUID.class),
				r.getObject("buyer_collector_id", UUID.class), r.getObject("seller_collector_id", UUID.class),
				r.getObject("adc_id", UUID.class), r.getLong("price_minor"), r.getLong("charge_minor"),
				r.getString("currency"), Status.valueOf(r.getString("status")), r.getObject("attempt_id", UUID.class),
				r.getString("provider"), r.getString("provider_ref"),
				payment == null ? null : AttemptStatus.valueOf(payment), instant(r, "expires_at"),
				instant(r, "capture_requested_at"), instant(r, "completed_at"), instant(r, "updated_at"));
	}

	private static Instant instant(ResultSet r, String column) throws SQLException {
		OffsetDateTime value = r.getObject(column, OffsetDateTime.class);
		return value == null ? null : value.toInstant();
	}

	private static OffsetDateTime at(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}
}
