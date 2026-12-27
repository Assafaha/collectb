package com.example.collectb.market.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.market.model.Bid;
import com.example.collectb.market.model.BidAnswer;

/**
 * Bids and answers (TR-09). The bid's row is locked before its answers and before anything in another context.
 * Internal: no authorization or eligibility check, and it knows nothing of who owns what, so the caller says who is
 * asking and which cards they can sell.
 */
@Service
public class BidService {

	public static final String CURRENCY = "USD";
	static final int MAX_OPEN = 10;
	/** Counts withdrawn ones too, so that bidding and withdrawing again and again cannot pester anyone. */
	static final int MAX_A_DAY = 30;
	private static final int LIST_LIMIT = 100;

	private static final String BID = """
			SELECT b.bid_id, b.buyer_collector_id, b.template_id, b.price_minor, b.currency,
				CASE WHEN b.status = 'OPEN' AND b.expires_at <= clock_timestamp() THEN 'EXPIRED' ELSE b.status END AS status,
				b.trade_id, b.created_at, b.expires_at, b.ended_at
			FROM bid b
			""";
	private static final String ANSWER = """
			SELECT a.answer_id, a.bid_id, a.seller_collector_id, a.adc_id, b.template_id, a.serial, a.price_minor,
				a.charge_minor, b.currency, a.status, a.created_at, a.ended_at
			FROM bid_answer a JOIN bid b ON b.bid_id = a.bid_id
			""";
	private static final String IS_OPEN = "b.status = 'OPEN' AND b.expires_at > clock_timestamp()";

	private final JdbcClient jdbc;

	public BidService(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * The bid this buyer already placed with this key, if any. Holds a lock on the buyer until the caller's transaction
	 * ends, so that repeats and the limits cannot race.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Bid> claimKey(UUID buyerCollectorId, String idempotencyKey) {
		jdbc.sql("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key, 0))")
				.param("key", "bid:" + buyerCollectorId).query(Integer.class).single();
		return jdbc.sql(BID + "WHERE b.buyer_collector_id = :c AND b.idempotency_key = :k").param("c", buyerCollectorId)
				.param("k", idempotencyKey).query(BidService::bid).optional();
	}

	/** @throws BidLimitException the buyer's open bids, or those of the last 24 hours, have reached the limit */
	@Transactional(propagation = Propagation.MANDATORY)
	public Bid open(UUID buyerCollectorId, UUID templateId, long priceMinor, Duration openFor, String idempotencyKey) {
		requireRoom(buyerCollectorId);
		UUID bidId = UUID.randomUUID();
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		jdbc.sql("""
				INSERT INTO bid (bid_id, buyer_collector_id, template_id, price_minor, currency, idempotency_key,
					created_at, expires_at)
				VALUES (:id, :c, :t, :p, :cur, :k, :now, :until)
				""").param("id", bidId).param("c", buyerCollectorId).param("t", templateId).param("p", priceMinor)
				.param("cur", CURRENCY).param("k", idempotencyKey).param("now", at(now))
				.param("until", at(now.plus(openFor))).update();
		return find(bidId).orElseThrow();
	}

	private void requireRoom(UUID buyerCollectorId) {
		int[] made = jdbc.sql("""
				SELECT count(*) FILTER (WHERE status = 'CONFIRMED' OR status = 'OPEN' AND expires_at > clock_timestamp()),
					count(*) FILTER (WHERE created_at > clock_timestamp() - interval '24 hours')
				FROM bid WHERE buyer_collector_id = :c
				""").param("c", buyerCollectorId).query((rs, n) -> new int[] { rs.getInt(1), rs.getInt(2) }).single();
		if (made[0] >= MAX_OPEN) {
			throw new BidLimitException("You already have " + MAX_OPEN + " open bids. Withdraw one or wait.");
		}
		if (made[1] >= MAX_A_DAY) {
			throw new BidLimitException("You can place " + MAX_A_DAY + " bids in 24 hours. Try again later.");
		}
	}

	/** Locks the bid and returns it as it is now; empty for an unknown one. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Bid> lock(UUID bidId) {
		// two steps: the state must be read after the lock is held, not before waiting for it
		jdbc.sql("SELECT 1 FROM bid WHERE bid_id = :b FOR UPDATE").param("b", bidId).query(Integer.class).optional();
		return find(bidId);
	}

	/** Ends a locked, open bid and closes its answers. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Bid withdraw(UUID bidId) {
		end(bidId, Bid.Status.WITHDRAWN);
		return find(bidId).orElseThrow();
	}

	/** The buyer's bids: those still running first, then the newest. */
	@Transactional(readOnly = true)
	public List<Bid> ofBuyer(UUID buyerCollectorId) {
		return jdbc.sql(BID + """
				WHERE b.buyer_collector_id = :c
				ORDER BY (b.status = 'CONFIRMED' OR b.status = 'OPEN' AND b.expires_at > clock_timestamp()) DESC,
					b.created_at DESC, b.bid_id LIMIT :limit
				""").param("c", buyerCollectorId).param("limit", LIST_LIMIT).query(BidService::bid).list();
	}

	/**
	 * Open bids of others for these cards, best price first, without those this collector answered or put aside.
	 *
	 * @param templateIds only of cards the collector can sell now: a bid shown for any other would reveal a sealed one
	 * @param goneAnswerIds answers whose card their owner can no longer sell; they may answer with another
	 */
	@Transactional(readOnly = true)
	public List<Bid> waitingFor(UUID collectorId, Collection<UUID> templateIds, Collection<UUID> goneAnswerIds) {
		if (templateIds.isEmpty()) {
			return List.of();
		}
		return jdbc.sql(BID + "WHERE " + IS_OPEN + """
				 AND b.template_id IN (:t) AND b.buyer_collector_id <> :c
				AND NOT EXISTS (SELECT 1 FROM bid_dismissal d WHERE d.bid_id = b.bid_id AND d.collector_id = :c)
				AND NOT EXISTS (SELECT 1 FROM bid_answer a WHERE a.bid_id = b.bid_id AND a.seller_collector_id = :c
					AND a.status IN ('OFFERED', 'CHOSEN') AND NOT a.answer_id = ANY (:gone))
				ORDER BY b.price_minor DESC, b.created_at, b.bid_id LIMIT :limit
				""").param("t", templateIds).param("c", collectorId).param("gone", goneAnswerIds.toArray(UUID[]::new)).param("limit", LIST_LIMIT).query(BidService::bid)
				.list();
	}

	/** Puts a bid out of this collector's sight. Tells nobody. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void dismiss(UUID bidId, UUID collectorId) {
		jdbc.sql("INSERT INTO bid_dismissal (bid_id, collector_id) VALUES (:b, :c) ON CONFLICT DO NOTHING")
				.param("b", bidId).param("c", collectorId).update();
	}

	/** The standing answer of this seller to a locked bid. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<BidAnswer> standingAnswer(UUID bidId, UUID sellerCollectorId) {
		return jdbc.sql(ANSWER + """
				WHERE a.bid_id = :b AND a.seller_collector_id = :s AND a.status IN ('OFFERED', 'CHOSEN')
				""").param("b", bidId).param("s", sellerCollectorId).query(BidService::answerRow).optional();
	}

	/** Answers a locked, open bid that this seller has no standing answer to. */
	@Transactional(propagation = Propagation.MANDATORY)
	public BidAnswer answer(UUID bidId, UUID sellerCollectorId, UUID adcId, long serial, long priceMinor,
			long chargeMinor) {
		UUID answerId = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO bid_answer (answer_id, bid_id, seller_collector_id, adc_id, serial, price_minor, charge_minor,
					created_at)
				VALUES (:id, :b, :s, :a, :n, :p, :ch, clock_timestamp())
				""").param("id", answerId).param("b", bidId).param("s", sellerCollectorId).param("a", adcId)
				.param("n", serial).param("p", priceMinor).param("ch", chargeMinor).update();
		return findAnswer(answerId).orElseThrow();
	}

	@Transactional(readOnly = true)
	public Optional<BidAnswer> findAnswer(UUID answerId) {
		return jdbc.sql(ANSWER + "WHERE a.answer_id = :id").param("id", answerId).query(BidService::answerRow)
				.optional();
	}

	/** Takes back an answer that is not chosen; its bid is locked. */
	@Transactional(propagation = Propagation.MANDATORY)
	public BidAnswer withdrawAnswer(UUID answerId) {
		jdbc.sql("""
				UPDATE bid_answer SET status = 'WITHDRAWN', ended_at = now()
				WHERE answer_id = :id AND status = 'OFFERED'
				""").param("id", answerId).update();
		return findAnswer(answerId).orElseThrow();
	}

	/** The standing answers to these bids, cheapest first. */
	@Transactional(readOnly = true)
	public List<BidAnswer> answersTo(Collection<UUID> bidIds) {
		if (bidIds.isEmpty()) {
			return List.of();
		}
		return jdbc.sql(ANSWER + """
				WHERE a.bid_id IN (:b) AND a.status IN ('OFFERED', 'CHOSEN') ORDER BY a.price_minor, a.created_at, a.answer_id
				""").param("b", bidIds).query(BidService::answerRow).list();
	}

	/** This seller's answers: standing ones first, then the newest. */
	@Transactional(readOnly = true)
	public List<BidAnswer> answersBy(UUID sellerCollectorId) {
		return jdbc.sql(ANSWER + """
				WHERE a.seller_collector_id = :s ORDER BY (a.status = 'OFFERED') DESC, a.created_at DESC, a.answer_id
				LIMIT :limit
				""").param("s", sellerCollectorId).param("limit", LIST_LIMIT).query(BidService::answerRow).list();
	}

	/** A locked, open bid and one of its answers became a sale. The other answers wait: it may still fail. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void confirm(UUID bidId, UUID answerId, UUID tradeId) {
		jdbc.sql("UPDATE bid SET status = 'CONFIRMED', trade_id = :t WHERE bid_id = :b AND status = 'OPEN'")
				.param("t", tradeId).param("b", bidId).update();
		jdbc.sql("UPDATE bid_answer SET status = 'CHOSEN' WHERE answer_id = :a AND bid_id = :b AND status = 'OFFERED'")
				.param("a", answerId).param("b", bidId).update();
	}

	/** The sale went through: the bid is done and nobody else needs to wait. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void complete(UUID tradeId) {
		UUID bidId = lockByTrade(tradeId);
		jdbc.sql("UPDATE bid SET status = 'COMPLETED', ended_at = now() WHERE bid_id = :b").param("b", bidId).update();
		closeAnswers(bidId);
	}

	/** The sale failed: the bid is open again for the time it has left, and so is the chosen answer. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void reopen(UUID tradeId) {
		UUID bidId = lockByTrade(tradeId);
		jdbc.sql("UPDATE bid SET status = 'OPEN', trade_id = NULL WHERE bid_id = :b").param("b", bidId).update();
		jdbc.sql("UPDATE bid_answer SET status = 'OFFERED' WHERE bid_id = :b AND status = 'CHOSEN'").param("b", bidId)
				.update();
		if (find(bidId).orElseThrow().status() == Bid.Status.EXPIRED) {
			end(bidId, Bid.Status.EXPIRED);
		}
	}

	private UUID lockByTrade(UUID tradeId) {
		return jdbc.sql("SELECT bid_id FROM bid WHERE trade_id = :t AND status = 'CONFIRMED' FOR UPDATE")
				.param("t", tradeId).query(UUID.class).single();
	}

	/** Those of the given bids whose sale is complete. */
	@Transactional(readOnly = true)
	public Set<UUID> completedAmong(Collection<UUID> bidIds) {
		return bidIds.isEmpty() ? Set.of()
				: Set.copyOf(jdbc.sql("SELECT bid_id FROM bid WHERE bid_id IN (:b) AND status = 'COMPLETED'")
						.param("b", bidIds).query(UUID.class).list());
	}

	/** Closes bids whose time is up. One being dealt with right now is left for later. */
	@Transactional
	public int expireDue(int limit) {
		List<UUID> due = jdbc.sql("""
				SELECT bid_id FROM bid WHERE status = 'OPEN' AND expires_at <= now()
				ORDER BY expires_at LIMIT :limit FOR UPDATE SKIP LOCKED
				""").param("limit", limit).query(UUID.class).list();
		due.forEach(bidId -> end(bidId, Bid.Status.EXPIRED));
		return due.size();
	}

	private void end(UUID bidId, Bid.Status status) {
		jdbc.sql("UPDATE bid SET status = :s, ended_at = now() WHERE bid_id = :b AND status = 'OPEN'")
				.param("s", status.name()).param("b", bidId).update();
		closeAnswers(bidId);
	}

	private void closeAnswers(UUID bidId) {
		jdbc.sql("UPDATE bid_answer SET status = 'CLOSED', ended_at = now() WHERE bid_id = :b AND status = 'OFFERED'")
				.param("b", bidId).update();
	}

	private Optional<Bid> find(UUID bidId) {
		return jdbc.sql(BID + "WHERE b.bid_id = :b").param("b", bidId).query(BidService::bid).optional();
	}

	private static Bid bid(ResultSet r, int n) throws SQLException {
		return new Bid(r.getObject("bid_id", UUID.class), r.getObject("buyer_collector_id", UUID.class),
				r.getObject("template_id", UUID.class), r.getLong("price_minor"), r.getString("currency"),
				Bid.Status.valueOf(r.getString("status")), r.getObject("trade_id", UUID.class), instant(r, "created_at"),
				instant(r, "expires_at"), instant(r, "ended_at"));
	}

	private static BidAnswer answerRow(ResultSet r, int n) throws SQLException {
		return new BidAnswer(r.getObject("answer_id", UUID.class), r.getObject("bid_id", UUID.class),
				r.getObject("seller_collector_id", UUID.class), r.getObject("adc_id", UUID.class),
				r.getObject("template_id", UUID.class), r.getLong("serial"), r.getLong("price_minor"),
				r.getLong("charge_minor"), r.getString("currency"), BidAnswer.Status.valueOf(r.getString("status")),
				instant(r, "created_at"), instant(r, "ended_at"));
	}

	private static Instant instant(ResultSet r, String column) throws SQLException {
		OffsetDateTime value = r.getObject(column, OffsetDateTime.class);
		return value == null ? null : value.toInstant();
	}

	private static OffsetDateTime at(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}
}
