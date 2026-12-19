package com.example.collectb.adc.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.model.AcquisitionType;

/**
 * Moves a sealed pack, and with it every ADC in it, to another collector (PK-33). The ledger moves first and the chain
 * transfer follows (D-05): the row in {@code pack_transfer} stays PENDING until the chain confirms it, and a pack's
 * transfers go to the chain in {@code sequence_no} order (PK-34). A chain failure never moves the ledger back.
 * Internal: no authorization or eligibility check of its own, so the caller passes the authenticated collector as the
 * sender.
 */
@Service
public class PackTransferService {

	@PersistenceContext
	private EntityManager em;

	private final OwnershipLedgerService ownership;

	public PackTransferService(OwnershipLedgerService ownership) {
		this.ownership = ownership;
	}

	/**
	 * The transfer this sender already made with this key, if any. Holds a lock on sender and key until the caller's
	 * transaction ends, so repeats sent together cannot both move a pack. Ask this before any other check: after a
	 * transfer the sender no longer holds the pack.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<PackTransfer> claimKey(UUID fromCollectorId, String idempotencyKey) {
		em.createNativeQuery("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key, 0))")
				.setParameter("key", "pack-transfer:" + fromCollectorId + ":" + idempotencyKey).getSingleResult();
		List<?> rows = em.createNativeQuery("""
				SELECT transfer_id, pack_id, from_collector_id, to_collector_id, created_at FROM pack_transfer
				WHERE from_collector_id = :c AND idempotency_key = :k
				""").setParameter("c", fromCollectorId).setParameter("k", idempotencyKey).getResultList();
		return rows.stream().map(Object[].class::cast)
				.map(r -> new PackTransfer((UUID) r[0], (UUID) r[1], (UUID) r[2], (UUID) r[3], instant(r[4])))
				.findFirst();
	}

	/**
	 * Locks the pack row, which opening takes too, and checks that the sender holds it sealed with every card issued and
	 * free to move. Ask this before looking at the recipient, so that a pack that cannot move says nothing about them.
	 *
	 * @return the pack's ADCs
	 * @throws PackNotFoundException        the sender does not hold the sealed pack
	 * @throws PackNotTransferableException a card is frozen, revoked, cancelled or already being moved
	 * @throws PackNotMintedYetException    a card is not issued yet (PK-34f)
	 * @throws PackStillMovingException      the pack's last transfer is not confirmed on the chain (PK-34g)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<UUID> requireTransferable(UUID packId, UUID fromCollectorId) {
		List<?> status = em.createNativeQuery("SELECT pack_status FROM pack WHERE pack_id = :p FOR UPDATE")
				.setParameter("p", packId).getResultList();
		if (!status.contains("SEALED")) {
			throw new PackNotFoundException();
		}
		List<?> found = em.createNativeQuery("""
				SELECT a.adc_id, o.collector_id,
					(a.asset_status = 'ACTIVE' AND a.issuance_status <> 'CANCELLED' AND o.status = 'ACTIVE'),
					a.issuance_status = 'ISSUED'
				FROM pack_adc pa
				JOIN adc a ON a.adc_id = pa.adc_id
				LEFT JOIN ownership_record o ON o.adc_id = pa.adc_id AND o.valid_to IS NULL
				WHERE pa.pack_id = :p ORDER BY a.adc_id FOR SHARE OF a
				""").setParameter("p", packId).getResultList();
		List<Object[]> cards = found.stream().map(Object[].class::cast).toList();
		if (cards.isEmpty() || !cards.stream().allMatch(card -> fromCollectorId.equals(card[1]))) {
			throw new PackNotFoundException();
		}
		if (!cards.stream().allMatch(card -> Boolean.TRUE.equals(card[2]))) {
			throw new PackNotTransferableException();
		}
		if (!cards.stream().allMatch(card -> Boolean.TRUE.equals(card[3]))) {
			throw new PackNotMintedYetException();
		}
		// not waiting for the chain would let a holder be skipped or blocked (PK-34g)
		if (!em.createNativeQuery("SELECT 1 FROM pack_transfer WHERE pack_id = :p AND chain_status <> 'CONFIRMED'")
				.setParameter("p", packId).setMaxResults(1).getResultList().isEmpty()) {
			throw new PackStillMovingException();
		}
		return cards.stream().map(card -> (UUID) card[0]).toList();
	}

	/**
	 * Moves all of the pack's ADCs, or none, in the caller's transaction, checking the pack again. The caller claims
	 * the key first.
	 *
	 * @throws PackNotFoundException        the sender does not hold the sealed pack
	 * @throws PackNotTransferableException a card is not free to move
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public PackTransfer transfer(UUID packId, UUID fromCollectorId, UUID toCollectorId, String idempotencyKey) {
		List<UUID> cards = requireTransferable(packId, fromCollectorId);
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS); // what the column keeps, so a repeat reads the same
		for (UUID card : cards) {
			ownership.move(card, toCollectorId, null, AcquisitionType.TRANSFER, now);
		}
		PackTransfer transfer = new PackTransfer(UUID.randomUUID(), packId, fromCollectorId, toCollectorId, now);
		em.createNativeQuery("""
				INSERT INTO pack_transfer (transfer_id, pack_id, sequence_no, from_collector_id, to_collector_id,
					idempotency_key, chain_status, created_at)
				SELECT :id, :p, coalesce(max(sequence_no), 0) + 1, :f, :t, :k, 'PENDING', :at
				FROM pack_transfer WHERE pack_id = :p
				""").setParameter("id", transfer.transferId()).setParameter("p", packId)
				.setParameter("f", fromCollectorId).setParameter("t", toCollectorId).setParameter("k", idempotencyKey)
				.setParameter("at", now).executeUpdate();
		return transfer;
	}

	private static Instant instant(Object value) {
		if (value instanceof Instant instant) {
			return instant;
		}
		if (value instanceof OffsetDateTime time) {
			return time.toInstant();
		}
		return ((Timestamp) value).toInstant();
	}
}
