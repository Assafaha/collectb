package com.example.collectb.adc.service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Promises one card to one purpose (TR-02), and decides which cards can be promised or moved at all. While a card is
 * reserved the ownership ledger refuses to move it for anything else. Lock order: the pack, the card, its reservation,
 * its open ownership row; a caller that needs the pack's sale locks that first. Internal: no authorization of its own,
 * so the caller passes the authenticated collector as the holder.
 */
@Service
public class CardReservationService {

	public enum Purpose {
		GIFT, SALE
	}

	@PersistenceContext
	private EntityManager em;

	/**
	 * Checks that the collector holds the card outside a sealed pack. Locks nothing.
	 *
	 * @return the opened pack the card came from, if any
	 * @throws CardNotFoundException they do not
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<UUID> requireHeld(UUID adcId, UUID collectorId) {
		List<?> rows = em.createNativeQuery("""
				SELECT p.pack_id, coalesce(p.pack_status, 'OPENED') FROM ownership_record o
				LEFT JOIN pack_adc pa ON pa.adc_id = o.adc_id
				LEFT JOIN pack p ON p.pack_id = pa.pack_id
				WHERE o.adc_id = :a AND o.collector_id = :c AND o.valid_to IS NULL
				""").setParameter("a", adcId).setParameter("c", collectorId).getResultList();
		if (rows.isEmpty() || !"OPENED".equals(((Object[]) rows.get(0))[1])) {
			throw new CardNotFoundException();
		}
		return Optional.ofNullable((UUID) ((Object[]) rows.get(0))[0]);
	}

	/**
	 * Reserves the card in the caller's transaction.
	 *
	 * @param referenceId what the card is promised to; it releases the reservation
	 * @throws CardNotFoundException   the collector does not hold the card, or it is in a sealed pack
	 * @throws CardNotMovableException reserved already, frozen, or not yet settled on the chain
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID reserve(UUID adcId, UUID collectorId, Purpose purpose, UUID referenceId) {
		lockMovable(adcId, collectorId, null);
		UUID reservationId = UUID.randomUUID();
		em.createNativeQuery("""
				INSERT INTO card_reservation (reservation_id, adc_id, collector_id, purpose, reference_id)
				VALUES (:id, :a, :c, :p, :r)
				""").setParameter("id", reservationId).setParameter("a", adcId).setParameter("c", collectorId)
				.setParameter("p", purpose.name()).setParameter("r", referenceId).executeUpdate();
		return reservationId;
	}

	/**
	 * Checks that the card reserved for this could still be moved by the collector who reserved it, and locks it.
	 *
	 * @throws CardNotFoundException   the reservation has ended, or its collector no longer holds the card
	 * @throws CardNotMovableException the card cannot move now
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void requireMovable(Purpose purpose, UUID referenceId) {
		List<?> rows = em.createNativeQuery("""
				SELECT adc_id, collector_id, reservation_id FROM card_reservation
				WHERE purpose = :p AND reference_id = :r AND status = 'ACTIVE'
				""").setParameter("p", purpose.name()).setParameter("r", referenceId).getResultList();
		if (rows.isEmpty()) {
			throw new CardNotFoundException();
		}
		Object[] row = (Object[]) rows.get(0);
		lockMovable((UUID) row[0], (UUID) row[1], (UUID) row[2]);
	}

	/** Frees the card again. Does nothing if the reservation has ended already. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void release(Purpose purpose, UUID referenceId) {
		em.createNativeQuery("""
				UPDATE card_reservation SET status = 'RELEASED', ended_at = now()
				WHERE purpose = :p AND reference_id = :r AND status = 'ACTIVE'
				""").setParameter("p", purpose.name()).setParameter("r", referenceId).executeUpdate();
	}

	/**
	 * Locks the card and checks that the collector may move it now.
	 *
	 * @param ownReservation the reservation the move is for, or null when there must be none
	 */
	void lockMovable(UUID adcId, UUID collectorId, UUID ownReservation) {
		List<?> pack = em.createNativeQuery("""
				SELECT pack_status FROM pack WHERE pack_id = (SELECT pack_id FROM pack_adc WHERE adc_id = :a) FOR SHARE
				""").setParameter("a", adcId).getResultList();
		List<?> card = em.createNativeQuery("""
				SELECT issuance_status = 'ISSUED' AND mint_status = 'CONFIRMED', asset_status = 'ACTIVE'
				FROM adc WHERE adc_id = :a FOR NO KEY UPDATE
				""").setParameter("a", adcId).getResultList();
		List<?> reservation = em.createNativeQuery("""
				SELECT reservation_id FROM card_reservation WHERE adc_id = :a AND status = 'ACTIVE' FOR UPDATE
				""", UUID.class).setParameter("a", adcId).getResultList();
		List<?> owner = em.createNativeQuery("""
				SELECT status FROM ownership_record
				WHERE adc_id = :a AND collector_id = :c AND valid_to IS NULL FOR UPDATE
				""").setParameter("a", adcId).setParameter("c", collectorId).getResultList();
		// first, so that only the holder learns anything else about the card
		if (card.isEmpty() || owner.isEmpty() || !pack.isEmpty() && !pack.contains("OPENED")) {
			throw new CardNotFoundException();
		}
		if (ownReservation == null ? !reservation.isEmpty() : !reservation.contains(ownReservation)) {
			throw CardNotMovableException.reserved();
		}
		Object[] state = (Object[]) card.get(0);
		if (!Boolean.TRUE.equals(state[1]) || !owner.contains("ACTIVE")) {
			throw CardNotMovableException.held();
		}
		if (!Boolean.TRUE.equals(state[0]) || isMovingOnChain(adcId)) {
			throw CardNotMovableException.confirming();
		}
	}

	/**
	 * The card's own last transfer, or its pack's. A pack can be opened while its own transfer is still on its way to the chain. If one of its cards moved first, the
	 * pack's tokens would no longer be in one wallet and that transfer could never succeed.
	 */
	private boolean isMovingOnChain(UUID adcId) {
		return !em.createNativeQuery("""
				SELECT 1 FROM pack_transfer t JOIN pack_adc pa ON pa.pack_id = t.pack_id
				WHERE pa.adc_id = :a AND t.chain_status <> 'CONFIRMED'
				UNION ALL
				SELECT 1 FROM card_transfer WHERE adc_id = :a AND chain_status <> 'CONFIRMED'
				""").setParameter("a", adcId).setMaxResults(1).getResultList().isEmpty();
	}
}
