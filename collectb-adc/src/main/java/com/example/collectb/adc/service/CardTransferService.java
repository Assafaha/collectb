package com.example.collectb.adc.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.model.AcquisitionType;

/**
 * Moves one card to another collector (TR-03). As for sealed packs the ledger moves first and the chain transfer
 * follows (TR-00, owner decision 2026-12-27): the row in {@code card_transfer} stays open until the chain confirms it,
 * and a chain failure never moves the ledger back. Internal: no authorization or eligibility check of its own.
 */
@Service
public class CardTransferService {

	/** What stands in the way of sending a card its owner sees. */
	public record Standing(boolean reserved, boolean confirming) {
	}

	@PersistenceContext
	private EntityManager em;

	private final CardReservationService reservations;
	private final OwnershipLedgerService ownership;

	public CardTransferService(CardReservationService reservations, OwnershipLedgerService ownership) {
		this.reservations = reservations;
		this.ownership = ownership;
	}

	/**
	 * Moves the reserved card from the collector who reserved it, in the caller's transaction, and uses the reservation
	 * up. The card is checked again: it may have been frozen since.
	 *
	 * @throws CardNotFoundException   the reservation has ended, or its collector no longer holds the card
	 * @throws CardNotMovableException the card cannot move now
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public CardTransfer transfer(CardReservationService.Purpose purpose, UUID referenceId, UUID toCollectorId) {
		List<?> rows = em.createNativeQuery("""
				SELECT reservation_id, adc_id, collector_id FROM card_reservation
				WHERE purpose = :p AND reference_id = :r AND status = 'ACTIVE'
				""").setParameter("p", purpose.name()).setParameter("r", referenceId).getResultList();
		if (rows.isEmpty()) {
			throw new CardNotFoundException();
		}
		Object[] row = (Object[]) rows.get(0);
		UUID reservationId = (UUID) row[0];
		UUID adcId = (UUID) row[1];
		UUID fromCollectorId = (UUID) row[2];
		reservations.lockMovable(adcId, fromCollectorId, reservationId);
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		ownership.move(adcId, toCollectorId, null, AcquisitionType.TRANSFER, now);
		em.createNativeQuery("""
				UPDATE card_reservation SET status = 'CONSUMED', ended_at = :at WHERE reservation_id = :id
				""").setParameter("at", now).setParameter("id", reservationId).executeUpdate();
		CardTransfer transfer = new CardTransfer(UUID.randomUUID(), adcId, fromCollectorId, toCollectorId, now);
		em.createNativeQuery("""
				INSERT INTO card_transfer (transfer_id, adc_id, reservation_id, from_collector_id, to_collector_id, created_at)
				VALUES (:id, :a, :r, :f, :t, :at)
				""").setParameter("id", transfer.transferId()).setParameter("a", adcId).setParameter("r", reservationId)
				.setParameter("f", fromCollectorId).setParameter("t", toCollectorId).setParameter("at", now)
				.executeUpdate();
		return transfer;
	}

	/** For cards the caller already established belong to the collector who asks. */
	@Transactional(readOnly = true)
	public Map<UUID, Standing> standingOf(Collection<UUID> adcIds) {
		if (adcIds.isEmpty()) {
			return Map.of();
		}
		List<?> rows = em.createNativeQuery("""
				SELECT a.adc_id,
					EXISTS (SELECT 1 FROM card_reservation r WHERE r.adc_id = a.adc_id AND r.status = 'ACTIVE'),
					EXISTS (SELECT 1 FROM card_transfer t WHERE t.adc_id = a.adc_id AND t.chain_status <> 'CONFIRMED')
					OR EXISTS (SELECT 1 FROM pack_transfer t JOIN pack_adc pa ON pa.pack_id = t.pack_id
						WHERE pa.adc_id = a.adc_id AND t.chain_status <> 'CONFIRMED')
				FROM adc a WHERE a.adc_id IN (:ids)
				""").setParameter("ids", adcIds).getResultList();
		return rows.stream().map(Object[].class::cast).collect(Collectors.toMap(r -> (UUID) r[0],
				r -> new Standing(Boolean.TRUE.equals(r[1]), Boolean.TRUE.equals(r[2]))));
	}
}
