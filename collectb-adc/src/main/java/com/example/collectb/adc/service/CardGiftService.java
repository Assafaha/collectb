package com.example.collectb.adc.service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.service.CardGift.Status;
import com.example.collectb.adc.service.CardReservationService.Purpose;

/**
 * Offers of a card to another collector (TR-06): OFFERED, then ACCEPTED, DECLINED, CANCELLED or EXPIRED. An open offer
 * holds the card's reservation. The offer's row is locked before anything else. Internal: no authorization or
 * eligibility check of its own, so the caller says who is asking.
 */
@Service
public class CardGiftService {

	static final Duration OPEN_FOR = Duration.ofDays(7);
	static final int MAX_OPEN = 10;
	/** Counts cancelled ones too, so that offering and cancelling again and again cannot pester anyone. */
	static final int MAX_A_DAY = 30;
	private static final int LIST_LIMIT = 100;

	/** An offer made earlier with the same key, and the code it was made with. */
	public record Made(CardGift gift, String recipientCode) {
	}

	private static final String SELECT = """
			SELECT g.gift_id, g.adc_id, g.from_collector_id, g.to_collector_id,
				CASE WHEN g.status = 'OFFERED' AND g.expires_at <= clock_timestamp() THEN 'EXPIRED' ELSE g.status END,
				a.template_id, a.serial, g.created_at, g.expires_at, g.ended_at, g.recipient_code
			FROM card_gift g JOIN adc a ON a.adc_id = g.adc_id
			""";

	@PersistenceContext
	private EntityManager em;

	private final CardReservationService reservations;

	public CardGiftService(CardReservationService reservations) {
		this.reservations = reservations;
	}

	/**
	 * The offer this sender already made with this key, if any. Holds a lock on the sender until the caller's
	 * transaction ends, so that repeats and the limit on open offers cannot race. Ask this before any other check.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Made> claimKey(UUID fromCollectorId, String idempotencyKey) {
		em.createNativeQuery("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key, 0))")
				.setParameter("key", "card-gift:" + fromCollectorId).getSingleResult();
		List<?> rows = em.createNativeQuery(SELECT + "WHERE g.from_collector_id = :c AND g.idempotency_key = :k")
				.setParameter("c", fromCollectorId).setParameter("k", idempotencyKey).getResultList();
		return rows.stream().map(Object[].class::cast).map(r -> new Made(gift(r), (String) r[10])).findFirst();
	}

	/** @throws TooManyOpenGiftsException the sender's open offers, or those of the last 24 hours, have reached the limit */
	@Transactional(propagation = Propagation.MANDATORY)
	public void requireRoom(UUID fromCollectorId) {
		Object[] made = (Object[]) em.createNativeQuery("""
				SELECT count(*) FILTER (WHERE status = 'OFFERED' AND expires_at > clock_timestamp()),
					count(*) FILTER (WHERE created_at > clock_timestamp() - interval '24 hours')
				FROM card_gift WHERE from_collector_id = :c
				""").setParameter("c", fromCollectorId).getSingleResult();
		if (((Number) made[0]).intValue() >= MAX_OPEN) {
			throw new TooManyOpenGiftsException(
					"You already have " + MAX_OPEN + " offers waiting for an answer. Cancel one or wait.");
		}
		if (((Number) made[1]).intValue() >= MAX_A_DAY) {
			throw new TooManyOpenGiftsException("You can offer " + MAX_A_DAY + " cards in 24 hours. Try again later.");
		}
	}

	/**
	 * Reserves the card and records the offer. The recipient is not known yet to be anyone: say who with
	 * {@link #address}, in the same transaction, once the card is known to be free.
	 *
	 * @throws CardNotFoundException   the sender does not hold the card
	 * @throws CardNotMovableException the card cannot be promised now
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID reserve(UUID adcId, UUID fromCollectorId) {
		UUID giftId = UUID.randomUUID();
		reservations.reserve(adcId, fromCollectorId, Purpose.GIFT, giftId);
		return giftId;
	}

	/** Records the offer for the card reserved under {@code giftId}. */
	@Transactional(propagation = Propagation.MANDATORY)
	public CardGift address(UUID giftId, UUID adcId, UUID fromCollectorId, UUID toCollectorId, String recipientCode,
			String idempotencyKey) {
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		em.createNativeQuery("""
				INSERT INTO card_gift (gift_id, adc_id, from_collector_id, to_collector_id, recipient_code,
					idempotency_key, created_at, expires_at)
				VALUES (:id, :a, :f, :t, :code, :k, :now, :until)
				""").setParameter("id", giftId).setParameter("a", adcId).setParameter("f", fromCollectorId)
				.setParameter("t", toCollectorId).setParameter("code", recipientCode).setParameter("k", idempotencyKey)
				.setParameter("now", now).setParameter("until", now.plus(OPEN_FOR)).executeUpdate();
		return find(giftId).orElseThrow();
	}

	/** Locks the offer and returns it as it is now; empty for an unknown one. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<CardGift> lock(UUID giftId) {
		// two steps: the state must be read after the lock is held, not before waiting for it
		em.createNativeQuery("SELECT 1 FROM card_gift WHERE gift_id = :g FOR UPDATE").setParameter("g", giftId)
				.getResultList();
		return find(giftId);
	}

	/** Ends a locked, open offer. Anything but ACCEPTED frees the card; accepting moves it, which uses the reservation up. */
	@Transactional(propagation = Propagation.MANDATORY)
	public CardGift end(UUID giftId, Status status) {
		em.createNativeQuery("UPDATE card_gift SET status = :s, ended_at = now() WHERE gift_id = :g AND status = 'OFFERED'")
				.setParameter("s", status.name()).setParameter("g", giftId).executeUpdate();
		if (status != Status.ACCEPTED) {
			reservations.release(Purpose.GIFT, giftId);
		}
		return find(giftId).orElseThrow();
	}

	/** The collector's offers, both ways: open ones first, then the newest. */
	@Transactional(readOnly = true)
	public List<CardGift> of(UUID collectorId) {
		List<?> rows = em.createNativeQuery(SELECT + """
				WHERE g.from_collector_id = :c OR g.to_collector_id = :c
				ORDER BY (g.status = 'OFFERED' AND g.expires_at > clock_timestamp()) DESC, g.created_at DESC, g.gift_id
				""").setParameter("c", collectorId).setMaxResults(LIST_LIMIT).getResultList();
		return rows.stream().map(Object[].class::cast).map(CardGiftService::gift).toList();
	}

	/** Closes offers whose time is up, which frees their cards. An offer being answered right now is left for later. */
	@Transactional
	public int expireDue(int limit) {
		List<?> due = em.createNativeQuery("""
				SELECT gift_id FROM card_gift WHERE status = 'OFFERED' AND expires_at <= now()
				ORDER BY expires_at FOR UPDATE SKIP LOCKED
				""", UUID.class).setMaxResults(limit).getResultList();
		due.forEach(giftId -> end((UUID) giftId, Status.EXPIRED));
		return due.size();
	}

	private Optional<CardGift> find(UUID giftId) {
		List<?> rows = em.createNativeQuery(SELECT + "WHERE g.gift_id = :g").setParameter("g", giftId).getResultList();
		return rows.stream().map(Object[].class::cast).map(CardGiftService::gift).findFirst();
	}

	private static CardGift gift(Object[] r) {
		return new CardGift((UUID) r[0], (UUID) r[1], (UUID) r[2], (UUID) r[3], Status.valueOf((String) r[4]),
				(UUID) r[5], ((Number) r[6]).longValue(), PackOpenService.instant(r[7]), PackOpenService.instant(r[8]),
				r[9] == null ? null : PackOpenService.instant(r[9]));
	}
}
